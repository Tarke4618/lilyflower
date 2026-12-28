use rusqlite::{params, Connection};
use std::collections::HashMap;

pub type Result<T> = std::result::Result<T, Box<dyn std::error::Error>>;
pub const DIM: usize = 512;
const BLOCK: usize = 32;
const BLOCKS: usize = DIM / BLOCK;
const PACKED: usize = DIM + BLOCKS * 4;

// The order matches Swatch in the UI. Neutral tones and dark oranges get
// their own buckets before classifying chromatic pixels by hue.
fn bucket(pixel: i32) -> usize {
    let r = ((pixel >> 16) & 255) as f32;
    let g = ((pixel >> 8) & 255) as f32;
    let b = (pixel & 255) as f32;
    let max = r.max(g).max(b);
    let range = max - r.min(g).min(b);
    if max < 43.0 {
        return 11;
    }
    if range < max * 0.16 {
        return if max > 215.0 { 9 } else { 10 };
    }
    let hue = if r == max {
        ((g - b) / range).rem_euclid(6.0)
    } else if g == max {
        (b - r) / range + 2.0
    } else {
        (r - g) / range + 4.0
    } * 60.0;
    match hue as u32 {
        15..=44 if max < 165.0 => 8,
        15..=44 => 1,
        45..=70 => 2,
        71..=163 => 3,
        164..=193 => 4,
        194..=252 => 5,
        253..=295 => 6,
        296..=343 => 7,
        _ if max > 210.0 && range < 120.0 => 7,
        _ => 0,
    }
}

pub fn palette(pixels: &[i32]) -> i32 {
    let mut counts = [0; 12];
    for &pixel in pixels {
        counts[bucket(pixel)] += 1;
    }
    let peak = counts.iter().max().copied().unwrap_or_default();
    let mut mask = 0;
    for (i, count) in counts.iter().enumerate() {
        if *count != 0 && (*count == peak || count * 100 >= pixels.len() * 12) {
            mask |= 1 << i;
        }
    }
    mask
}

fn unit(mut vector: Vec<f32>) -> Result<Vec<f32>> {
    let norm = vector.iter().map(|x| x * x).sum::<f32>().sqrt();
    if vector.len() != DIM || !norm.is_finite() || norm <= f32::EPSILON {
        return Err("Invalid TinyCLIP vector".into());
    }
    for x in &mut vector {
        *x /= norm;
    }
    Ok(vector)
}

// Only stored image features are quantized. TinyCLIP has a few large outliers;
// scaling each group separately keeps them from drowning out smaller features.
fn pack(vector: &[f32]) -> Result<[u8; PACKED]> {
    if vector.len() != DIM || vector.iter().any(|x| !x.is_finite()) {
        return Err("Invalid TinyCLIP vector".into());
    }
    let mut bytes = [0u8; PACKED];
    let mut scales = [0f32; BLOCKS];
    let mut norm = 0.0;
    for (i, block) in vector.as_chunks::<BLOCK>().0.iter().enumerate() {
        let max = block.iter().fold(0f32, |m, x| m.max(x.abs()));
        if max <= f32::EPSILON {
            continue;
        }
        let scale = max / 127.0;
        scales[i] = scale;
        let mut squared = 0i32;
        for (j, value) in block.iter().enumerate() {
            let q = (value / scale).round() as i8;
            bytes[i * BLOCK + j] = q as u8;
            squared += (q as i32) * (q as i32);
        }
        norm += squared as f32 * scale * scale;
    }
    if norm == 0.0 || !norm.is_finite() {
        return Err("Empty or out-of-range TinyCLIP vector".into());
    }
    let inverse = norm.sqrt().recip();
    for (dst, scale) in bytes[DIM..].as_chunks_mut::<4>().0.iter_mut().zip(scales) {
        *dst = (scale * inverse).to_le_bytes();
    }
    Ok(bytes)
}

fn cosine(bytes: &[u8], query: &[f32]) -> Result<f32> {
    if bytes.len() != PACKED {
        return Err("Invalid index record".into());
    }
    let mut score = 0.0;
    for ((block, q), scale) in bytes[..DIM]
        .as_chunks::<BLOCK>()
        .0
        .iter()
        .zip(query.as_chunks::<BLOCK>().0)
        .zip(bytes[DIM..].as_chunks::<4>().0)
    {
        // Independent lanes let the compiler vectorize the dot product.
        let mut sum = [0f32; 8];
        for i in 0..BLOCK {
            sum[i % 8] += (block[i] as i8 as f32) * q[i];
        }
        score += sum.iter().sum::<f32>() * f32::from_le_bytes(*scale);
    }
    Ok(score)
}

fn prepare(db: &mut Connection) -> Result<()> {
    let version: i32 = db.pragma_query_value(None, "user_version", |r| r.get(0))?;
    if version == 3 {
        return Ok(());
    }
    if version == 2 {
        // Early 1.0.1 builds already have compact vectors. An unknown stamp
        // is filled in when we next see the same URI, mtime and byte length.
        let tx = db.transaction()?;
        tx.execute_batch(
            "ALTER TABLE media ADD COLUMN stamp INTEGER NOT NULL DEFAULT 0;
             PRAGMA user_version = 3;",
        )?;
        tx.commit()?;
        return Ok(());
    }
    if version != 0 {
        return Err("Unsupported index version".into());
    }
    let tx = db.transaction()?;
    let legacy: bool = tx.query_row(
        "SELECT EXISTS(SELECT 1 FROM sqlite_master WHERE type='table' AND name='media')",
        [],
        |row| row.get(0),
    )?;
    if legacy {
        tx.execute_batch("ALTER TABLE media RENAME TO previous_media;")?;
    }
    tx.execute_batch(&format!(
        "CREATE TABLE media (
             id TEXT PRIMARY KEY NOT NULL, colors INTEGER NOT NULL,
             vector BLOB NOT NULL CHECK(length(vector) = {PACKED}),
             stamp INTEGER NOT NULL DEFAULT 0
         ) WITHOUT ROWID;"
    ))?;
    // v1.0 stored raw floats. Migrate in a single transaction, one row at a
    // time, so upgrades do not have to decode every photo and video again.
    if legacy {
        let mut read = tx.prepare("SELECT id, colors, vector FROM previous_media")?;
        let mut write = tx.prepare("INSERT INTO media (id, colors, vector) VALUES (?, ?, ?)")?;
        let mut rows = read.query([])?;
        let mut values = [0f32; DIM];
        while let Some(row) = rows.next()? {
            let bytes = row.get_ref(2)?.as_blob()?;
            if bytes.len() != DIM * 4 {
                continue;
            }
            for (v, b) in values.iter_mut().zip(bytes.as_chunks::<4>().0) {
                *v = f32::from_le_bytes(*b);
            }
            if let Ok(packed) = pack(&values) {
                write.execute(params![
                    row.get_ref(0)?.as_str()?,
                    row.get::<_, i32>(1)?,
                    packed.as_slice()
                ])?;
            }
        }
    }
    tx.execute_batch("DROP TABLE IF EXISTS previous_media; PRAGMA user_version = 3;")?;
    tx.commit()?;
    if legacy {
        db.execute_batch("VACUUM;")?;
    }
    Ok(())
}

/// Keys contain the media identity and its revision, never the image itself.
/// The caller sends a NUL-separated list (NUL is illegal in both paths and URIs).
fn positions(keys: &str) -> HashMap<&str, usize> {
    keys.split_terminator('\0')
        .enumerate()
        .map(|(i, key)| (key, i))
        .collect()
}

// Linux file keys survive moves. Require matching modification time AND size
// as well as the identity stamp. MediaStore generations are local to volumes
// and may be shared by unrelated rows; never match them across URIs.
fn local_file(key: &str, stamp: i64) -> Option<(i64, i64, u64)> {
    if stamp == 0 || !key.starts_with("file:") {
        return None;
    }
    let (uri_time, bytes) = key.rsplit_once('|')?;
    let (_, time) = uri_time.rsplit_once('|')?;
    Some((stamp, time.parse().ok()?, bytes.parse().ok()?))
}

pub struct Index(Connection);

impl Index {
    pub fn open(path: &str) -> Result<Self> {
        let mut db = Connection::open(path)?;
        db.execute_batch("PRAGMA secure_delete = ON;")?;
        prepare(&mut db)?;
        // This database is a regenerable cache. Bound WAL growth and avoid a
        // full disk sync after processing every individual photograph.
        db.execute_batch(
            "PRAGMA journal_mode = WAL;
             PRAGMA synchronous = NORMAL;
             PRAGMA wal_autocheckpoint = 128;
             PRAGMA journal_size_limit = 524288;",
        )?;
        Ok(Self(db))
    }

    /// Retire removed, modified, and newly inaccessible rows in one transaction.
    pub fn reconcile(&mut self, keys: &str, stamps: &[i64], copies: &str) -> Result<Vec<i32>> {
        let count = keys.split_terminator('\0').count();
        if !stamps.is_empty() && stamps.len() != count {
            return Err("Missing file identities".into());
        }
        if keys.is_empty() {
            // Clear a whole library without copying all of its paths into RAM.
            if self.0.execute("DELETE FROM media", [])? > 0 {
                self.0
                    .execute_batch("VACUUM; PRAGMA wal_checkpoint(TRUNCATE);")?;
            }
            return Ok(Vec::new());
        }
        let wanted = positions(keys);
        let mut colors = vec![-1; count];
        let tx = self.0.transaction()?;
        let mut stale = Vec::new();
        let mut unstamped = Vec::new();
        {
            let mut select = tx.prepare("SELECT id, colors, stamp FROM media")?;
            let mut cursor = select.query([])?;
            while let Some(row) = cursor.next()? {
                let key = row.get_ref(0)?.as_str()?;
                let stamp: i64 = row.get(2)?;
                if let Some((&requested, &i)) = wanted.get_key_value(key) {
                    let current = stamps.get(i).copied().unwrap_or_default();
                    if stamp == current || stamp == 0 {
                        colors[i] = row.get(1)?;
                        if stamp != current {
                            // Borrow the caller's key instead of copying each
                            // path during the first scan of a legacy library.
                            unstamped.push((requested, current));
                        }
                        continue;
                    }
                }
                stale.push((key.to_owned(), stamp, row.get::<_, i32>(1)?));
            }
        }
        let removed = !stale.is_empty();
        if removed {
            let mut missing = HashMap::new();
            if !stamps.is_empty() && stale.iter().any(|(k, s, _)| local_file(k, *s).is_some()) {
                for (&key, &i) in &wanted {
                    if colors[i] < 0 {
                        if let Some(id) = local_file(key, stamps[i]) {
                            missing.insert(id, (key, i));
                        }
                    }
                }
            }
            let mut rename = tx.prepare("UPDATE OR IGNORE media SET id = ? WHERE id = ?")?;
            let mut remove = tx.prepare("DELETE FROM media WHERE id = ?")?;
            for (key, stamp, mask) in stale {
                if let Some((next, i)) = local_file(&key, stamp).and_then(|id| missing.remove(&id))
                {
                    if rename.execute(params![next, key])? == 1 {
                        colors[i] = mask;
                        continue;
                    }
                }
                remove.execute([key])?;
            }
        }
        // Only explicit, verified source/destination pairs from this scan.
        // Keep the packed vector in SQLite and give the new row its own stamp.
        // Do this before adopting legacy rows whose identity we do not know.
        if !copies.is_empty() && !stamps.is_empty() {
            let mut insert = tx.prepare(
                "INSERT OR IGNORE INTO media (id, colors, vector, stamp)
                 SELECT ?, colors, vector, ? FROM media WHERE id = ? AND stamp = ?",
            )?;
            let mut pairs = copies.split_terminator('\0');
            while let (Some(from), Some(to)) = (pairs.next(), pairs.next()) {
                let (Some(&src), Some(&dst)) = (wanted.get(from), wanted.get(to)) else {
                    continue;
                };
                if colors[src] < 0 || colors[dst] >= 0 || stamps[src] == 0 || stamps[dst] == 0 {
                    continue;
                }
                if insert.execute(params![to, stamps[dst], from, stamps[src]])? == 1 {
                    colors[dst] = colors[src];
                }
            }
        }
        if !unstamped.is_empty() {
            let mut set = tx.prepare("UPDATE media SET stamp = ? WHERE id = ?")?;
            for (key, stamp) in unstamped {
                set.execute(params![stamp, key])?;
            }
        }
        tx.commit()?;
        if removed {
            self.0.execute_batch("PRAGMA wal_checkpoint(TRUNCATE);")?;
        }
        Ok(colors)
    }

    pub fn save(&self, key: &str, colors: i32, features: Vec<f32>, stamp: i64) -> Result<()> {
        let bytes = pack(&features)?;
        self.0
            .prepare_cached(
                "INSERT OR REPLACE INTO media (id, colors, vector, stamp) VALUES (?, ?, ?, ?)",
            )?
            .execute(params![key, colors, bytes.as_slice(), stamp])?;
        Ok(())
    }

    /// Stream one vector at a time, returning scores aligned with the caller's
    /// list. No gallery-sized in-memory copy of the embeddings is needed.
    pub fn scores(&self, keys: &str, query: Vec<f32>) -> Result<Vec<f32>> {
        let q = unit(query)?;
        let mut scores = vec![f32::NEG_INFINITY; keys.split_terminator('\0').count()];
        if scores.len() <= 32 {
            let mut get = self
                .0
                .prepare_cached("SELECT vector FROM media WHERE id = ?")?;
            for (result, id) in scores.iter_mut().zip(keys.split_terminator('\0')) {
                if let Some(row) = get.query([id])?.next()? {
                    *result = cosine(row.get_ref(0)?.as_blob()?, &q)?;
                }
            }
            return Ok(scores);
        }
        let wanted = positions(keys);
        let mut select = self.0.prepare_cached("SELECT id, vector FROM media")?;
        let mut cursor = select.query([])?;
        while let Some(row) = cursor.next()? {
            let Some(&i) = wanted.get(row.get_ref(0)?.as_str()?) else {
                continue;
            };
            scores[i] = cosine(row.get_ref(1)?.as_blob()?, &q)?;
        }
        Ok(scores)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tracks_changes_and_limits_results_to_visible_items() -> Result<()> {
        let mut db = Index::open(":memory:")?;
        let mut v = vec![0.0; DIM];
        v[0] = 4.0;
        db.save("cat", 1, v.clone(), 0)?;
        v.swap(0, 1);
        db.save("sea", 32, v.clone(), 0)?;
        assert_eq!(db.reconcile("sea\0cat\0new", &[], "")?, [32, 1, -1]);
        assert_eq!(db.scores("cat\0sea", v.clone())?, [0.0, 1.0]);
        assert_eq!(db.reconcile("cat", &[], "")?, [1]);
        assert!(db.scores("sea", v)?[0].is_infinite());
        assert!(db.reconcile("", &[], "")?.is_empty());
        assert_eq!(db.reconcile("cat", &[], "")?, [-1]);
        Ok(())
    }

    #[test]
    fn detects_replacements_and_recognizes_local_moves_only() -> Result<()> {
        let mut db = Index::open(":memory:")?;
        let v = vec![1.; DIM];
        db.save("file:/a/one.jpg|55|100", 8, v.clone(), 413)?;
        db.save("file:/a/two.jpg|55|100", 9, v.clone(), 414)?;
        db.save("content://images/1|55|100", 10, v.clone(), 28)?;
        db.save("content://images/3|55|100", 11, v.clone(), 29)?;
        let next = "file:/b/one.jpg|55|100\0file:/a/two.jpg|55|100\0content://images/2|55|100\0content://images/3|55|100";
        assert!(db.reconcile(next, &[413], "").is_err());
        assert_eq!(
            db.reconcile(next, &[413, 415, 28, 32], "")?,
            [8, -1, -1, -1]
        );
        assert!(db.scores("file:/a/one.jpg|55|100", v.clone())?[0].is_infinite());
        assert!(db.scores(next, v)?[0] > 0.99);
        assert_eq!(db.reconcile("file:/b/one.jpg|55|101", &[413], "")?, [-1]);
        Ok(())
    }

    #[test]
    fn copies_keep_their_own_identity_and_survive_removing_the_source() -> Result<()> {
        let mut db = Index::open(":memory:")?;
        let v: Vec<_> = (0..DIM).map(|i| (i as f32).sin()).collect();
        db.save("source", 17, v.clone(), 11)?;
        db.save("existing", 32, vec![1.0; DIM], 12)?;
        let files = "new\0existing\0source\0another";
        let copies = "source\0new\0source\0existing\0source\0another\0";
        assert_eq!(
            db.reconcile(files, &[13, 12, 11, 14], copies)?,
            [17, 32, 17, 17]
        );
        let scores = db.scores(files, v.clone())?;
        assert_eq!(scores[0], scores[2]);
        assert_eq!(scores[3], scores[2]);
        assert_ne!(scores[1], scores[2]);
        assert_eq!(db.reconcile("new\0another", &[13, 15], "")?, [17, -1]);
        assert_eq!(db.scores("new", v)?, [scores[2]]);
        Ok(())
    }

    #[test]
    fn missing_replaced_and_unstamped_files_do_not_supply_copy_data() -> Result<()> {
        let mut db = Index::open(":memory:")?;
        for (id, stamp) in [("gone", 7), ("changed", 8), ("legacy", 0), ("same", 9)] {
            db.save(id, 1, vec![1.0; DIM], stamp)?;
        }
        let files = "changed\0legacy\0same\0a\0b\0c\0d\0e";
        let copies = "gone\0a\0changed\0b\0legacy\0c\0same\0d\0same\0hidden\0missing\0e";
        assert_eq!(
            db.reconcile(files, &[18, 2, 9, 3, 4, 5, 0, 6], copies)?,
            [-1, 1, 1, -1, -1, -1, -1, -1]
        );
        assert!(db.scores("hidden", vec![1.0; DIM])?[0].is_infinite());
        Ok(())
    }

    #[test]
    fn adopts_compact_indexes_without_reencoding_then_validates_stamps() -> Result<()> {
        let mut raw = Connection::open_in_memory()?;
        raw.execute_batch(
            "CREATE TABLE media (id TEXT PRIMARY KEY, colors INTEGER, vector BLOB) WITHOUT ROWID;
             INSERT INTO media VALUES ('photo', 24, zeroblob(576));
             PRAGMA user_version = 2;",
        )?;
        prepare(&mut raw)?;
        prepare(&mut raw)?;
        let mut db = Index(raw);
        assert_eq!(db.reconcile("photo", &[100], "")?, [24]);
        assert_eq!(db.reconcile("photo", &[100], "")?, [24]);
        assert_eq!(db.reconcile("photo", &[101], "")?, [-1]);
        Ok(())
    }

    #[test]
    fn invalid_embeddings_cannot_poison_results() {
        assert!(unit(vec![f32::NAN; DIM]).is_err());
        assert!(unit(vec![0.; DIM]).is_err());
        assert!(unit(vec![1.; 8]).is_err());
        assert!(pack(&[f32::INFINITY; DIM]).is_err());
        assert!(pack(&[f32::MAX; DIM]).is_err());
        assert!(pack(&[0.; DIM]).is_err());
        assert!(pack(&[1.; 4]).is_err());
    }

    #[test]
    fn an_outlier_does_not_erase_other_blocks() -> Result<()> {
        let mut image = vec![0.; DIM];
        image[0] = 1.0;
        image[DIM - 1] = -0.001;
        let packed = pack(&image)?;
        let mut query = vec![0.; DIM];
        query[DIM - 1] = 1.;
        assert!((cosine(&packed, &query)? + 0.001).abs() < 1e-7);
        Ok(())
    }

    #[test]
    fn migrates_float_index_without_losing_colors_or_ranking() -> Result<()> {
        let mut raw = Connection::open_in_memory()?;
        raw.execute_batch("CREATE TABLE media (id TEXT PRIMARY KEY, colors INTEGER, vector BLOB CHECK(length(vector) = 2048));")?;
        let image = unit((0..DIM).map(|i| (i as f32).sin()).collect())?;
        let blob: Vec<u8> = image.iter().flat_map(|v| v.to_le_bytes()).collect();
        raw.execute("INSERT INTO media VALUES ('old', 5, ?)", [blob])?;
        prepare(&mut raw)?;
        prepare(&mut raw)?;
        let mut db = Index(raw);
        assert_eq!(db.reconcile("old\0new", &[19, 20], "")?, [5, -1]);
        let result = db.scores("old\0new", image)?;
        assert!((result[0] - 1.0).abs() < 0.0001);
        assert!(result[1].is_infinite());
        assert_eq!(db.reconcile("old", &[19], "")?, [5]);
        assert_eq!(db.reconcile("old", &[21], "")?, [-1]);
        Ok(())
    }

    #[test]
    fn filtered_and_streamed_scores_agree_with_float_reference() -> Result<()> {
        let db = Index::open(":memory:")?;
        let query = unit((0..DIM).map(|i| (i as f32 * 0.73).cos()).collect())?;
        let mut keys = Vec::new();
        for i in 0..100 {
            let k = format!("media{i}");
            let v = unit((0..DIM).map(|j| ((i + j) as f32 * 0.72).sin()).collect())?;
            let reference: f32 = v.iter().zip(&query).map(|(x, y)| x * y).sum();
            db.save(&k, 1, v, 0)?;
            assert!((db.scores(&k, query.clone())?[0] - reference).abs() < 0.002);
            keys.push(k);
        }
        keys.reverse();
        let ranked = db.scores(&keys.join("\0"), query.clone())?;
        for (key, score) in keys.iter().zip(ranked) {
            assert_eq!(db.scores(key, query.clone())?[0], score);
        }
        Ok(())
    }

    #[test]
    fn colors_exclude_small_outliers() {
        let mut pixels = vec![0xff1414; 70];
        pixels.extend_from_slice(&[0x1122ee; 28]);
        pixels.extend_from_slice(&[0xffffff; 2]);
        assert_eq!(palette(&pixels), 1 | (1 << 5));
        assert_eq!(palette(&[0, 0xAAAAAA, 0xFFFFFF]), 0b111 << 9);
    }
}

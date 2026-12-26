use rusqlite::{params, Connection};
use std::collections::HashMap;

pub type Result<T> = std::result::Result<T, Box<dyn std::error::Error>>;
pub const DIM: usize = 512;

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

/// Keys contain the media identity and its revision, never the image itself.
/// The caller sends a NUL-separated list (NUL is illegal in both paths and URIs).
fn positions(keys: &str) -> HashMap<&str, usize> {
    keys.split_terminator('\0')
        .enumerate()
        .map(|(i, key)| (key, i))
        .collect()
}

pub struct Index(Connection);

impl Index {
    pub fn open(path: &str) -> Result<Self> {
        let db = Connection::open(path)?;
        db.execute_batch(
            "PRAGMA secure_delete = ON;
             CREATE TABLE IF NOT EXISTS media (
                 id TEXT PRIMARY KEY NOT NULL, colors INTEGER NOT NULL,
                 vector BLOB NOT NULL CHECK(length(vector) = 2048)
             );",
        )?;
        Ok(Self(db))
    }

    /// Retire removed, modified, and newly inaccessible rows in one transaction.
    pub fn reconcile(&mut self, keys: &str) -> Result<Vec<i32>> {
        let wanted = positions(keys);
        let mut colors = vec![-1; keys.split_terminator('\0').count()];
        let tx = self.0.transaction()?;
        let mut stale = Vec::new();
        {
            let mut select = tx.prepare("SELECT id, colors FROM media")?;
            let mut cursor = select.query([])?;
            while let Some(row) = cursor.next()? {
                let key = row.get_ref(0)?.as_str()?;
                if let Some(&i) = wanted.get(key) {
                    colors[i] = row.get(1)?;
                } else {
                    stale.push(key.to_owned());
                }
            }
        }
        if !stale.is_empty() {
            let mut remove = tx.prepare("DELETE FROM media WHERE id = ?")?;
            for key in stale {
                remove.execute([key])?;
            }
        }
        tx.commit()?;
        Ok(colors)
    }

    pub fn save(&self, key: &str, colors: i32, features: Vec<f32>) -> Result<()> {
        let bytes: Vec<u8> = unit(features)?
            .into_iter()
            .flat_map(f32::to_le_bytes)
            .collect();
        self.0.execute(
            "INSERT OR REPLACE INTO media (id, colors, vector) VALUES (?, ?, ?)",
            params![key, colors, bytes],
        )?;
        Ok(())
    }

    /// Stream one vector at a time, returning scores aligned with the caller's
    /// list. No gallery-sized in-memory copy of the embeddings is needed.
    pub fn scores(&self, keys: &str, query: Vec<f32>) -> Result<Vec<f32>> {
        let q = unit(query)?;
        let wanted = positions(keys);
        let mut scores = vec![f32::NEG_INFINITY; keys.split_terminator('\0').count()];
        let mut select = self.0.prepare("SELECT id, vector FROM media")?;
        let mut cursor = select.query([])?;
        while let Some(row) = cursor.next()? {
            let Some(&i) = wanted.get(row.get_ref(0)?.as_str()?) else {
                continue;
            };
            let bytes = row.get_ref(1)?.as_blob()?;
            scores[i] = bytes
                .as_chunks::<4>()
                .0
                .iter()
                .zip(&q)
                .map(|(v, x)| f32::from_le_bytes(*v) * x)
                .sum();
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
        db.save("cat", 1, v.clone())?;
        v.swap(0, 1);
        db.save("sea", 32, v.clone())?;
        assert_eq!(db.reconcile("sea\0cat\0new")?, [32, 1, -1]);
        assert_eq!(db.scores("cat\0sea", v.clone())?, [0.0, 1.0]);
        assert_eq!(db.reconcile("cat")?, [1]);
        assert!(db.scores("sea", v)?[0].is_infinite());
        assert!(db.reconcile("")?.is_empty());
        assert_eq!(db.reconcile("cat")?, [-1]);
        Ok(())
    }

    #[test]
    fn invalid_embeddings_cannot_poison_results() {
        assert!(unit(vec![f32::NAN; DIM]).is_err());
        assert!(unit(vec![0.; DIM]).is_err());
        assert!(unit(vec![1.; 8]).is_err());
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

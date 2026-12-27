//! CLIP's byte-level BPE. Token IDs come from the ordering of the byte alphabet
//! followed by its word-final forms, then the ranks of the learned merges.
use unicode_general_category::{get_general_category, GeneralCategory::*};
use unicode_normalization::UnicodeNormalization;

const START: u16 = 49406;
const END: u16 = 49407;
const MAX_LENGTH: usize = 77;

const BYTES: &[u8; 256] = include_bytes!(concat!(env!("OUT_DIR"), "/alphabet.bin"));
const PAIRS: &[[u8; 6]] = include_bytes!(concat!(env!("OUT_DIR"), "/merges.bin"))
    .as_chunks::<6>()
    .0;

fn merge(left: u16, right: u16) -> Option<u16> {
    let key = (left as u32) << 16 | right as u32;
    let pos = PAIRS
        .binary_search_by_key(&key, |b| u32::from_le_bytes([b[0], b[1], b[2], b[3]]))
        .ok()?;
    Some(u16::from_le_bytes([PAIRS[pos][4], PAIRS[pos][5]]))
}

#[derive(PartialEq)]
enum Kind {
    Letters,
    Number,
    Other,
}

fn kind(c: char) -> Kind {
    match get_general_category(c) {
        UppercaseLetter | LowercaseLetter | TitlecaseLetter | ModifierLetter | OtherLetter => {
            Kind::Letters
        }
        DecimalNumber | LetterNumber | OtherNumber => Kind::Number,
        _ => Kind::Other,
    }
}

// CLIP groups letters and punctuation, splits numbers one digit at a time,
// and treats English contractions as single words.
fn word_len(text: &str) -> usize {
    if text.starts_with('\'') {
        for suffix in ["'s", "'t", "'re", "'ve", "'m", "'ll", "'d"] {
            if text.starts_with(suffix) {
                return suffix.len();
            }
        }
    }
    let mut chars = text.char_indices();
    let first = chars.next().unwrap().1;
    let group = kind(first);
    if group == Kind::Number {
        return first.len_utf8();
    }
    chars
        .find(|&(_, c)| c.is_whitespace() || kind(c) != group)
        .map_or(text.len(), |(offset, _)| offset)
}

fn word(text: &str) -> Vec<u16> {
    let mut tokens: Vec<_> = text.bytes().map(|b| BYTES[b as usize] as u16).collect();
    *tokens.last_mut().unwrap() += 256;
    loop {
        let best = tokens
            .windows(2)
            .filter_map(|w| {
                let pair = (w[0], w[1]);
                merge(w[0], w[1]).map(|id| (id, pair))
            })
            .min();
        let Some((id, pair)) = best else {
            return tokens;
        };
        let mut written = 0;
        let mut i = 0;
        while i < tokens.len() {
            if tokens[i] == pair.0 && tokens.get(i + 1) == Some(&pair.1) {
                tokens[written] = id;
                i += 2;
            } else {
                tokens[written] = tokens[i];
                i += 1;
            }
            written += 1;
        }
        tokens.truncate(written);
    }
}

pub fn encode(text: &str) -> Vec<i64> {
    let normalized = text
        .chars()
        .take(512)
        .nfc()
        .collect::<String>()
        .to_lowercase();
    let mut ids = vec![START as i64];
    let mut rest = normalized.trim_start();
    while !rest.is_empty() {
        let (next, after) = rest.split_at(word_len(rest));
        rest = after.trim_start();
        ids.extend(word(next).into_iter().map(i64::from));
        if ids.len() >= MAX_LENGTH - 1 {
            ids.truncate(MAX_LENGTH - 1);
            break;
        }
    }
    ids.push(END as i64);
    ids
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn matches_published_tokenizer() {
        assert_eq!(
            encode("White dog with black spots"),
            [49406, 1579, 1929, 593, 1449, 7670, 49407]
        );
        assert_eq!(
            encode("tiny  cafe\u{301} 2026"),
            [49406, 5591, 15304, 273, 271, 273, 277, 49407]
        );
        assert_eq!(encode("red flowers"), [49406, 736, 4023, 49407]);
    }

    #[test]
    fn preserves_end_marker_when_truncated() {
        let ids = encode(&"trees ".repeat(200));
        assert_eq!(ids.len(), MAX_LENGTH);
        assert_eq!(ids.last(), Some(&(END as i64)));
    }
}

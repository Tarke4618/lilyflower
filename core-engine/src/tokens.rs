//! CLIP's byte-level BPE. Token IDs come from the ordering of the byte alphabet
//! followed by its word-final forms, then the ranks of the learned merges.
use regex::Regex;
use std::{collections::HashMap, sync::LazyLock};
use unicode_normalization::UnicodeNormalization;

const START: u16 = 49406;
const END: u16 = 49407;
const MAX_LENGTH: usize = 77;

struct Tokenizer {
    bytes: [u16; 256],
    pairs: HashMap<(u16, u16), u16>,
    words: Regex,
}

impl Tokenizer {
    fn new() -> Self {
        let mut alphabet: Vec<u8> = (33..=126).chain(161..=172).chain(174..=255).collect();
        let mut chars: Vec<char> = alphabet.iter().copied().map(char::from).collect();
        let mut escaped = 256;
        for byte in 0..=255 {
            if !alphabet.contains(&byte) {
                alphabet.push(byte);
                chars.push(char::from_u32(escaped).unwrap());
                escaped += 1;
            }
        }
        let mut bytes = [0; 256];
        let mut ids = HashMap::new();
        for (i, (&byte, &c)) in alphabet.iter().zip(&chars).enumerate() {
            bytes[byte as usize] = i as u16;
            ids.insert(c.to_string(), i as u16);
            ids.insert(format!("{c}</w>"), i as u16 + 256);
        }
        let mut pairs = HashMap::new();
        for (rank, line) in include_str!("../assets/merges.txt")
            .lines()
            .skip(1)
            .enumerate()
        {
            let (left, right) = line.split_once(' ').unwrap();
            let id = 512 + rank as u16;
            pairs.insert((ids[left], ids[right]), id);
            ids.insert(format!("{left}{right}"), id);
        }
        assert_eq!(pairs.len(), START as usize - 512);
        Self {
            bytes,
            pairs,
            words: Regex::new(r"'s|'t|'re|'ve|'m|'ll|'d|[\p{L}]+|[\p{N}]|[^\s\p{L}\p{N}]+")
                .unwrap(),
        }
    }

    fn word(&self, text: &str) -> Vec<u16> {
        let mut tokens: Vec<_> = text.bytes().map(|b| self.bytes[b as usize]).collect();
        *tokens.last_mut().unwrap() += 256;
        loop {
            let best = tokens
                .windows(2)
                .filter_map(|w| {
                    let pair = (w[0], w[1]);
                    self.pairs.get(&pair).map(|&id| (id, pair))
                })
                .min();
            let Some((id, pair)) = best else {
                return tokens;
            };
            let mut out = Vec::with_capacity(tokens.len() - 1);
            let mut i = 0;
            while i < tokens.len() {
                if tokens[i] == pair.0 && tokens.get(i + 1) == Some(&pair.1) {
                    out.push(id);
                    i += 2;
                } else {
                    out.push(tokens[i]);
                    i += 1;
                }
            }
            tokens = out;
        }
    }
}

pub fn encode(text: &str) -> Vec<i64> {
    static CLIP: LazyLock<Tokenizer> = LazyLock::new(Tokenizer::new);
    let normalized = text
        .chars()
        .take(512)
        .nfc()
        .collect::<String>()
        .to_lowercase();
    let mut ids = vec![START as i64];
    for m in CLIP.words.find_iter(&normalized) {
        ids.extend(CLIP.word(m.as_str()).into_iter().map(i64::from));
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

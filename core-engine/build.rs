//! Compile the CLIP vocabulary once. The app only ships a byte alphabet and
//! sorted (left ID, right ID, merge ID) triples; no startup parser or hash map.
use std::{collections::HashMap, env, fs, path::PathBuf};

fn main() {
    println!("cargo:rerun-if-changed=assets/merges.txt");
    let out = PathBuf::from(env::var_os("OUT_DIR").unwrap());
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
    let mut bytes = [0u8; 256];
    let mut ids = HashMap::new();
    for (i, (&byte, &c)) in alphabet.iter().zip(&chars).enumerate() {
        bytes[byte as usize] = i as u8;
        ids.insert(c.to_string(), i as u16);
        ids.insert(format!("{c}</w>"), i as u16 + 256);
    }
    let vocab = fs::read_to_string("assets/merges.txt").unwrap();
    let mut pairs = Vec::new();
    for (rank, line) in vocab.lines().skip(1).enumerate() {
        let (left, right) = line.split_once(' ').unwrap();
        let id = 512 + rank as u16;
        let key = (ids[left] as u32) << 16 | ids[right] as u32;
        pairs.push((key, id));
        ids.insert(format!("{left}{right}"), id);
    }
    pairs.sort_unstable();
    assert_eq!(pairs.len(), 49406 - 512);
    assert!(pairs.windows(2).all(|w| w[0].0 != w[1].0));
    let mut table = Vec::with_capacity(pairs.len() * 6);
    for (key, id) in pairs {
        table.extend(key.to_le_bytes());
        table.extend(id.to_le_bytes());
    }
    fs::write(out.join("alphabet.bin"), bytes).unwrap();
    fs::write(out.join("merges.bin"), table).unwrap();
}

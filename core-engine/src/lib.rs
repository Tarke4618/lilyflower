use std::path::Path;
use walkdir::WalkDir;
use chrono::{DateTime, Utc};
use std::fs;
use std::fs::File;
use std::io::BufReader;

pub struct MediaFile {
    pub path: String,
    pub created_at: DateTime<Utc>,
    pub is_video: bool,
    pub size: u64,
}

pub fn scan_directory(path: &str) -> Vec<MediaFile> {
    let mut media_files = Vec::new();
    
    for entry in WalkDir::new(path).into_iter().filter_map(|e| e.ok()) {
        let p = entry.path();
        if p.is_file() {
            let extension = p.extension()
                .and_then(|s| s.to_str())
                .unwrap_or("")
                .to_lowercase();
            
            let is_photo = matches!(extension.as_str(), "jpg" | "jpeg" | "png");
            let is_video = matches!(extension.as_str(), "mp4" | "mov" | "mkv");
            
            if is_photo || is_video {
                if let Ok(metadata) = fs::metadata(p) {
                    let mut created_at: DateTime<Utc> = metadata.created()
                        .ok()
                        .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
                        .map(|d| DateTime::from_timestamp(d.as_secs() as i64, 0).unwrap_or(Utc::now()))
                        .unwrap_or(Utc::now());

                    // Try to get EXIF date for photos
                    if is_photo {
                        if let Ok(file) = File::open(p) {
                            let mut reader = BufReader::new(file);
                            let exifreader = exif::Reader::new();
                            if let Ok(exif) = exifreader.read_from_container(&mut reader) {
                                if let Some(field) = exif.get_field(exif::Tag::DateTimeOriginal, exif::In::PRIMARY) {
                                    // Parse EXIF date format "YYYY:MM:DD HH:MM:SS"
                                    // (Simplified for this MVP)
                                }
                            }
                        }
                    }

                    media_files.push(MediaFile {
                        path: p.to_string_lossy().into_owned(),
                        created_at,
                        is_video,
                        size: metadata.len(),
                    });
                }
            }
        }
    }
    media_files
}

mod index;
mod tokens;

use index::{Index, Result, DIM};
use jni::{
    objects::{JFloatArray, JIntArray, JLongArray, JObject, JString},
    sys::{jfloatArray, jint, jintArray, jlong, jlongArray},
    JNIEnv,
};
use std::sync::Mutex;

// The JVM never owns raw native pointers. The lock also serializes short SQLite
// operations from the indexer and the interactive search dispatcher.
static DATABASE: Mutex<Option<(String, Index)>> = Mutex::new(None);

fn with_index<T>(path: String, work: impl FnOnce(&mut Index) -> Result<T>) -> Result<T> {
    let mut guard = DATABASE.lock().map_err(|_| "Search database unavailable")?;
    if guard.as_ref().map(|(p, _)| p) != Some(&path) {
        let db = Index::open(&path)?;
        *guard = Some((path, db));
    }
    work(&mut guard.as_mut().unwrap().1)
}

fn bridge<T: Default>(mut env: JNIEnv, work: impl FnOnce(&mut JNIEnv) -> Result<T>) -> T {
    match work(&mut env) {
        Ok(value) => value,
        Err(error) => {
            let _ = env.throw_new("java/lang/IllegalStateException", error.to_string());
            T::default()
        }
    }
}

fn vector(env: &JNIEnv, input: &JFloatArray) -> Result<Vec<f32>> {
    if env.get_array_length(input)? != DIM as i32 {
        return Err("Expected a 512-dimensional embedding".into());
    }
    let mut result = vec![0.0; DIM];
    env.get_float_array_region(input, 0, &mut result)?;
    Ok(result)
}

// The JDK's Files.move on Unix can treat two hard links as a successful
// no-op, and its existence check races a subsequent overwriting rename(2).
// Let the filesystem decide atomically whether the name is still available.
#[cfg(target_os = "linux")]
#[no_mangle]
pub extern "system" fn Java_lilyflower_LinuxMoves_rename(
    env: JNIEnv,
    _: JObject,
    source: JString,
    target: JString,
) -> jint {
    use std::{ffi::CString, io::Error};

    bridge(env, |env| {
        let from = CString::new(String::from(env.get_string(&source)?))?;
        let to = CString::new(String::from(env.get_string(&target)?))?;
        // SAFETY: Both paths are live, nul-terminated strings for this call.
        let result = unsafe {
            libc::renameat2(
                libc::AT_FDCWD,
                from.as_ptr(),
                libc::AT_FDCWD,
                to.as_ptr(),
                libc::RENAME_NOREPLACE,
            )
        };
        if result == 0 {
            return Ok(0);
        }
        let error = Error::last_os_error();
        match error.raw_os_error() {
            Some(libc::EEXIST) => Ok(1),
            Some(libc::EXDEV) => Ok(2),
            _ => Err(error.into()),
        }
    })
}

// Close only the caller's cache: another library may already be in use.
// Dropping SQLite's last connection checkpoints and removes the WAL.
#[no_mangle]
pub extern "system" fn Java_lilyflower_Native_release(mut env: JNIEnv, _: JObject, path: JString) {
    let Ok(name) = env.get_string(&path).map(String::from) else {
        return;
    };
    if let Ok(mut guard) = DATABASE.lock() {
        if guard.as_ref().is_some_and(|(p, _)| *p == name) {
            *guard = None;
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_lilyflower_Native_tokens(
    env: JNIEnv,
    _: JObject,
    text: JString,
) -> jlongArray {
    bridge(env, |env| {
        let ids = tokens::encode(&String::from(env.get_string(&text)?));
        let result = env.new_long_array(ids.len() as i32)?;
        env.set_long_array_region(&result, 0, &ids)?;
        Ok(result.into_raw())
    })
}

#[no_mangle]
pub extern "system" fn Java_lilyflower_Native_reconcile(
    env: JNIEnv,
    _: JObject,
    path: JString,
    keys: JString,
    stamps: JLongArray,
    copies: JString,
) -> jintArray {
    bridge(env, |env| {
        let keys = String::from(env.get_string(&keys)?);
        let copies = String::from(env.get_string(&copies)?);
        let mut ids = vec![0; env.get_array_length(&stamps)? as usize];
        if !ids.is_empty() {
            env.get_long_array_region(&stamps, 0, &mut ids)?;
        }
        let colors = with_index(env.get_string(&path)?.into(), |db| {
            db.reconcile(&keys, &ids, &copies)
        })?;
        let result = env.new_int_array(colors.len() as i32)?;
        env.set_int_array_region(&result, 0, &colors)?;
        Ok(result.into_raw())
    })
}

#[no_mangle]
pub extern "system" fn Java_lilyflower_Native_save(
    env: JNIEnv,
    _: JObject,
    path: JString,
    key: JString,
    input: JFloatArray,
    pixels: JIntArray,
    stamp: jlong,
) -> jint {
    bridge(env, |env| {
        let key = String::from(env.get_string(&key)?);
        let features = vector(env, &input)?;
        let mut rgb = vec![0; env.get_array_length(&pixels)? as usize];
        env.get_int_array_region(&pixels, 0, &mut rgb)?;
        let colors = index::palette(&rgb);
        with_index(env.get_string(&path)?.into(), |db| {
            db.save(&key, colors, features, stamp)
        })?;
        Ok(colors)
    })
}

#[no_mangle]
pub extern "system" fn Java_lilyflower_Native_scores(
    env: JNIEnv,
    _: JObject,
    path: JString,
    keys: JString,
    input: JFloatArray,
) -> jfloatArray {
    bridge(env, |env| {
        let keys = String::from(env.get_string(&keys)?);
        let query = vector(env, &input)?;
        let scores = with_index(env.get_string(&path)?.into(), |db| db.scores(&keys, query))?;
        let result = env.new_float_array(scores.len() as i32)?;
        env.set_float_array_region(&result, 0, &scores)?;
        Ok(result.into_raw())
    })
}

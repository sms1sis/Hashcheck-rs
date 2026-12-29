//! JNI bindings for the Android app.
//!
//! The Kotlin side is `app.hashcheck.NativeBridge`; every `Java_app_hashcheck_NativeBridge_*`
//! function below is one of its `external fun`s. Errors become Java exceptions
//! (`RuntimeException`, or `CancellationException` when the progress listener
//! asked to stop); a Rust panic never unwinds into the JVM.

use hashcheck_core::{
    Algorithm, HashError, find_entry, hash_reader_multi_pipelined, hash_text, hashes_equal,
    is_valid_hex, normalize_hash, parse_checksum_file, resolve_algorithm,
};
use jni::Env;
use jni::EnvUnowned;
use jni::objects::{JObject, JObjectArray, JString, JValue};
use jni::strings::JNIString;
use jni::sys::{JNI_FALSE, JNI_TRUE, jboolean, jint, jobjectArray, jstring};
use jni::{jni_sig, jni_str};
use std::fs::File;
use std::panic::{AssertUnwindSafe, catch_unwind};

/// Call the progress listener at most once per this many bytes.
const REPORT_EVERY: u64 = 1024 * 1024;

enum Fail {
    Message(String),
    Cancelled,
    /// A Java exception is already pending; just return to the JVM.
    JavaException,
}

impl From<jni::errors::Error> for Fail {
    fn from(e: jni::errors::Error) -> Self {
        match e {
            jni::errors::Error::JavaException => Fail::JavaException,
            other => Fail::Message(other.to_string()),
        }
    }
}

/// Run `body`, turning errors and panics into a pending Java exception and
/// returning `fallback`.
fn guarded<'l, T>(
    env: &mut Env<'l>,
    fallback: T,
    body: impl FnOnce(&mut Env<'l>) -> Result<T, Fail>,
) -> T {
    let failure = match catch_unwind(AssertUnwindSafe(|| body(env))) {
        Ok(Ok(value)) => return value,
        Ok(Err(f)) => f,
        Err(_) => Fail::Message("native code panicked".to_string()),
    };
    match failure {
        Fail::JavaException => {}
        Fail::Cancelled => {
            let _ = env.throw_new(
                jni_str!("java/util/concurrent/CancellationException"),
                jni_str!("cancelled"),
            );
        }
        Fail::Message(msg) => {
            if !env.exception_check() {
                let message = JNIString::new(msg);
                let _ = env.throw_new(jni_str!("java/lang/RuntimeException"), message);
            }
        }
    }
    fallback
}

fn guarded_native<'l, T>(
    mut env: EnvUnowned<'l>,
    fallback: T,
    body: impl FnOnce(&mut Env<'l>) -> Result<T, Fail>,
) -> T
where
    T: Default,
{
    env.with_env(|env| Ok::<T, jni::errors::Error>(guarded(env, fallback, body)))
        .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

fn read_string(env: &mut Env, s: &JString) -> Result<String, Fail> {
    Ok(s.try_to_string(env)?)
}

fn parse_algorithm(name: &str) -> Result<Algorithm, Fail> {
    name.parse::<Algorithm>()
        .map_err(|e| Fail::Message(e.to_string()))
}

fn read_algorithms(env: &mut Env, array: &JObjectArray<JString>) -> Result<Vec<Algorithm>, Fail> {
    let len = array.len(env)?;
    let mut out = Vec::with_capacity(len);
    for i in 0..len {
        let item = array.get_element(env, i)?;
        let name = read_string(env, &item)?;
        out.push(parse_algorithm(&name)?);
    }
    if out.is_empty() {
        return Err(Fail::Message("no algorithm given".to_string()));
    }
    Ok(out)
}

fn to_java_array<'l>(
    env: &mut Env<'l>,
    items: &[String],
) -> Result<JObjectArray<'l, JString<'l>>, Fail> {
    let array = JObjectArray::<JString>::new(env, items.len(), &JString::null())?;
    for (i, item) in items.iter().enumerate() {
        let s = env.new_string(item)?;
        array.set_element(env, i, &s)?;
    }
    Ok(array)
}

/// Take ownership of a file descriptor (from `ParcelFileDescriptor.detachFd()`).
/// The descriptor is closed when the returned `File` is dropped.
#[cfg(unix)]
fn take_fd(fd: jint) -> Result<File, Fail> {
    use std::os::fd::FromRawFd;
    if fd < 0 {
        return Err(Fail::Message("invalid file descriptor".to_string()));
    }
    // SAFETY: the caller hands over a descriptor it no longer uses.
    Ok(unsafe { File::from_raw_fd(fd) })
}

#[cfg(not(unix))]
fn take_fd(_fd: jint) -> Result<File, Fail> {
    Err(Fail::Message(
        "file descriptors are only supported on Unix".to_string(),
    ))
}

/// `NativeBridge.version(): String`
#[unsafe(no_mangle)]
pub extern "system" fn Java_app_hashcheck_NativeBridge_version<'l>(
    env: EnvUnowned<'l>,
    _this: JObject<'l>,
) -> jstring {
    guarded_native(env, std::ptr::null_mut(), |env| {
        Ok(env.new_string(env!("CARGO_PKG_VERSION"))?.into_raw())
    })
}

/// `NativeBridge.algorithms(): Array<String>` – every supported algorithm name.
#[unsafe(no_mangle)]
pub extern "system" fn Java_app_hashcheck_NativeBridge_algorithms<'l>(
    env: EnvUnowned<'l>,
    _this: JObject<'l>,
) -> jobjectArray {
    guarded_native(env, std::ptr::null_mut(), |env| {
        let names: Vec<String> = Algorithm::ALL
            .iter()
            .map(|a| a.name().to_string())
            .collect();
        Ok(to_java_array(env, &names)?.into_raw())
    })
}

/// `NativeBridge.hashText(algorithm: String, text: String): String`
#[unsafe(no_mangle)]
pub extern "system" fn Java_app_hashcheck_NativeBridge_hashText<'l>(
    env: EnvUnowned<'l>,
    _this: JObject<'l>,
    algorithm: JString<'l>,
    text: JString<'l>,
) -> jstring {
    guarded_native(env, std::ptr::null_mut(), |env| {
        let algo = parse_algorithm(&read_string(env, &algorithm)?)?;
        let text = read_string(env, &text)?;
        Ok(env.new_string(hash_text(algo, &text))?.into_raw())
    })
}

/// `NativeBridge.hashFd(algorithms: Array<String>, fd: Int, listener: ProgressListener?): Array<String>`
///
/// Hashes the whole file behind `fd` in one pass and returns the hex digests
/// in the order the algorithms were given. Takes ownership of `fd`.
/// `listener.onProgress(bytesRead): Boolean` is called now and then; return
/// `false` to cancel, which throws `CancellationException`.
#[unsafe(no_mangle)]
pub extern "system" fn Java_app_hashcheck_NativeBridge_hashFd<'l>(
    env: EnvUnowned<'l>,
    _this: JObject<'l>,
    algorithms: JObjectArray<'l, JString<'l>>,
    fd: jint,
    listener: JObject<'l>,
) -> jobjectArray {
    // Own the descriptor first so it is closed on every path out of here.
    let file = take_fd(fd);
    guarded_native(env, std::ptr::null_mut(), |env| {
        let file = file?;
        let algos = read_algorithms(env, &algorithms)?;

        let mut last_reported = 0u64;
        let mut callback_failure: Option<Fail> = None;
        let result = hash_reader_multi_pipelined(&algos, file, |done| {
            if listener.is_null() || done - last_reported < REPORT_EVERY {
                return true;
            }
            last_reported = done;
            let call = env.call_method(
                &listener,
                jni_str!("onProgress"),
                jni_sig!("(J)Z"),
                &[JValue::Long(done as i64)],
            );
            match call.and_then(|v| v.z()) {
                Ok(keep_going) => keep_going,
                Err(e) => {
                    callback_failure = Some(e.into());
                    false
                }
            }
        });

        match result {
            Ok(pairs) => {
                let digests: Vec<String> = pairs.into_iter().map(|(_, hex)| hex).collect();
                Ok(to_java_array(env, &digests)?.into_raw())
            }
            Err(HashError::Cancelled) => Err(callback_failure.unwrap_or(Fail::Cancelled)),
            Err(HashError::Io(e)) => Err(Fail::Message(format!("read failed: {e}"))),
        }
    })
}

/// `NativeBridge.compare(a: String, b: String): Boolean` – tolerant hash equality.
#[unsafe(no_mangle)]
pub extern "system" fn Java_app_hashcheck_NativeBridge_compare<'l>(
    env: EnvUnowned<'l>,
    _this: JObject<'l>,
    a: JString<'l>,
    b: JString<'l>,
) -> jboolean {
    guarded_native(env, JNI_FALSE, |env| {
        let a = read_string(env, &a)?;
        let b = read_string(env, &b)?;
        Ok(if hashes_equal(&a, &b) {
            JNI_TRUE
        } else {
            JNI_FALSE
        })
    })
}

/// `NativeBridge.isValidHex(s: String): Boolean`
#[unsafe(no_mangle)]
pub extern "system" fn Java_app_hashcheck_NativeBridge_isValidHex<'l>(
    env: EnvUnowned<'l>,
    _this: JObject<'l>,
    s: JString<'l>,
) -> jboolean {
    guarded_native(env, JNI_FALSE, |env| {
        let s = read_string(env, &s)?;
        Ok(if is_valid_hex(&s) {
            JNI_TRUE
        } else {
            JNI_FALSE
        })
    })
}

/// `NativeBridge.normalizeHash(s: String): String`
#[unsafe(no_mangle)]
pub extern "system" fn Java_app_hashcheck_NativeBridge_normalizeHash<'l>(
    env: EnvUnowned<'l>,
    _this: JObject<'l>,
    s: JString<'l>,
) -> jstring {
    guarded_native(env, std::ptr::null_mut(), |env| {
        let s = read_string(env, &s)?;
        Ok(env.new_string(normalize_hash(&s))?.into_raw())
    })
}

/// `NativeBridge.detectAlgorithms(hash: String): Array<String>` – algorithm
/// names that could have produced a digest of this length, most likely first.
/// Empty if the text is not valid hex.
#[unsafe(no_mangle)]
pub extern "system" fn Java_app_hashcheck_NativeBridge_detectAlgorithms<'l>(
    env: EnvUnowned<'l>,
    _this: JObject<'l>,
    hash: JString<'l>,
) -> jobjectArray {
    guarded_native(env, std::ptr::null_mut(), |env| {
        let hash = read_string(env, &hash)?;
        let names: Vec<String> = if is_valid_hex(&hash) {
            Algorithm::candidates_for_hex_len(normalize_hash(&hash).len())
                .into_iter()
                .map(|a| a.name().to_string())
                .collect()
        } else {
            Vec::new()
        };
        Ok(to_java_array(env, &names)?.into_raw())
    })
}

/// `NativeBridge.weakAlgorithms(): Array<String>` – names of algorithms that
/// only catch accidental corruption, not deliberate tampering.
#[unsafe(no_mangle)]
pub extern "system" fn Java_app_hashcheck_NativeBridge_weakAlgorithms<'l>(
    env: EnvUnowned<'l>,
    _this: JObject<'l>,
) -> jobjectArray {
    guarded_native(env, std::ptr::null_mut(), |env| {
        let names: Vec<String> = Algorithm::ALL
            .iter()
            .filter(|a| a.is_weak())
            .map(|a| a.name().to_string())
            .collect();
        Ok(to_java_array(env, &names)?.into_raw())
    })
}

/// `NativeBridge.lookupChecksum(checksumFileText: String, fileName: String): Array<String>`
///
/// Finds the entry for `fileName` in the text of a checksum file. Returns an
/// empty array if there is none, otherwise `[hash, algorithmName]` where
/// `algorithmName` is empty if the algorithm cannot be determined.
#[unsafe(no_mangle)]
pub extern "system" fn Java_app_hashcheck_NativeBridge_lookupChecksum<'l>(
    env: EnvUnowned<'l>,
    _this: JObject<'l>,
    checksum_file_text: JString<'l>,
    file_name: JString<'l>,
) -> jobjectArray {
    guarded_native(env, std::ptr::null_mut(), |env| {
        let text = read_string(env, &checksum_file_text)?;
        let name = read_string(env, &file_name)?;
        let entries = parse_checksum_file(&text);
        let found: Vec<String> = match find_entry(&entries, &name) {
            Some(entry) => vec![
                entry.hash.clone(),
                resolve_algorithm(entry, None)
                    .map(|a| a.name().to_string())
                    .unwrap_or_default(),
            ],
            None => Vec::new(),
        };
        Ok(to_java_array(env, &found)?.into_raw())
    })
}

/// `NativeBridge.parseChecksumFile(text: String): Array<String>`
///
/// Flattened triples: `[hash, fileName, algorithmName, hash, fileName, ...]`.
/// `fileName` is empty for a bare hash; `algorithmName` is empty when the
/// file format does not name one.
#[unsafe(no_mangle)]
pub extern "system" fn Java_app_hashcheck_NativeBridge_parseChecksumFile<'l>(
    env: EnvUnowned<'l>,
    _this: JObject<'l>,
    text: JString<'l>,
) -> jobjectArray {
    guarded_native(env, std::ptr::null_mut(), |env| {
        let text = read_string(env, &text)?;
        let mut flat = Vec::new();
        for entry in parse_checksum_file(&text) {
            flat.push(entry.hash);
            flat.push(entry.file);
            flat.push(
                entry
                    .algorithm
                    .map(|a| a.name().to_string())
                    .unwrap_or_default(),
            );
        }
        Ok(to_java_array(env, &flat)?.into_raw())
    })
}

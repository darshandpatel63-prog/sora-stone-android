//! Sora Stone – native game core.
//!
//! Layers:
//! * `engine`   – pure rules (board, clears, scoring, skills, hints)
//! * `profile`  – wallet, unlocks, missions, login calendar, ad ladder
//! * `session`  – state machine + JSON command API used by the Android UI
//! * JNI glue   – compiled only for Android (see bottom of file)
#![allow(
    clippy::needless_range_loop,
    clippy::should_implement_trait,
    clippy::unnecessary_map_or,
    clippy::collapsible_match,
    clippy::manual_strip,
    clippy::bool_comparison
)]

pub mod catalog;
pub mod engine;
pub mod games;
pub mod gmissions;
pub mod pieces;
pub mod profile;
pub mod rng;
pub mod session;
pub mod sim;
pub mod wallet;

pub use session::Session;

#[cfg(target_os = "android")]
mod android {
    use super::Session;
    use jni::objects::{JClass, JString};
    use jni::sys::{jlong, jstring};
    use jni::JNIEnv;
    use serde_json::Value;
    use std::sync::Mutex;

    fn get_string(env: &mut JNIEnv, s: &JString) -> String {
        env.get_string(s).map(|j| j.into()).unwrap_or_default()
    }

    fn make(env: &mut JNIEnv, s: &str) -> jstring {
        env.new_string(s)
            .map(|j| j.into_raw())
            .unwrap_or(std::ptr::null_mut())
    }

    #[no_mangle]
    pub extern "system" fn Java_com_sorastone_game_NativeCore_nativeCreate(
        mut env: JNIEnv,
        _class: JClass,
        saved: JString,
        now_ms: jlong,
        date_key: JString,
    ) -> jlong {
        let saved = get_string(&mut env, &saved);
        let date = get_string(&mut env, &date_key);
        let session = Box::new(Mutex::new(Session::new(&saved, now_ms, &date)));
        Box::into_raw(session) as jlong
    }

    #[no_mangle]
    pub extern "system" fn Java_com_sorastone_game_NativeCore_nativeCall(
        mut env: JNIEnv,
        _class: JClass,
        handle: jlong,
        cmd: JString,
        args: JString,
        now_ms: jlong,
        date_key: JString,
    ) -> jstring {
        if handle == 0 {
            return make(&mut env, "{\"error\":\"no session\"}");
        }
        let cmd = get_string(&mut env, &cmd);
        let args_s = get_string(&mut env, &args);
        let date = get_string(&mut env, &date_key);
        let args: Value = serde_json::from_str(&args_s).unwrap_or(Value::Null);
        let m = unsafe { &*(handle as *const Mutex<Session>) };
        // A Rust panic must never unwind into the JVM: catch it and report an error JSON instead.
        let out = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| match m.lock() {
            Ok(mut s) => s.call(&cmd, &args, now_ms, &date),
            Err(poisoned) => poisoned.into_inner().call(&cmd, &args, now_ms, &date),
        }))
        .unwrap_or_else(|_| "{\"error\":\"core panic\"}".to_string());
        make(&mut env, &out)
    }

    #[no_mangle]
    pub extern "system" fn Java_com_sorastone_game_NativeCore_nativeSave(
        mut env: JNIEnv,
        _class: JClass,
        handle: jlong,
    ) -> jstring {
        if handle == 0 {
            return make(&mut env, "");
        }
        let m = unsafe { &*(handle as *const Mutex<Session>) };
        let out = m.lock().map(|s| s.save()).unwrap_or_default();
        make(&mut env, &out)
    }

    #[no_mangle]
    pub extern "system" fn Java_com_sorastone_game_NativeCore_nativeLoad2048(
        mut env: JNIEnv,
        _class: JClass,
        handle: jlong,
        saved: JString,
        now_ms: jlong,
    ) {
        if handle == 0 {
            return;
        }
        let saved = get_string(&mut env, &saved);
        let m = unsafe { &*(handle as *const Mutex<Session>) };
        let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| match m.lock() {
            Ok(mut s) => {
                s.load_2048(&saved, now_ms);
            }
            Err(p) => {
                p.into_inner().load_2048(&saved, now_ms);
            }
        }));
    }

    #[no_mangle]
    pub extern "system" fn Java_com_sorastone_game_NativeCore_nativeSave2048(
        mut env: JNIEnv,
        _class: JClass,
        handle: jlong,
    ) -> jstring {
        if handle == 0 {
            return make(&mut env, "");
        }
        let m = unsafe { &*(handle as *const Mutex<Session>) };
        let out = m.lock().map(|s| s.save_2048()).unwrap_or_default();
        make(&mut env, &out)
    }

    #[no_mangle]
    pub extern "system" fn Java_com_sorastone_game_NativeCore_nativeLoadNm(
        mut env: JNIEnv,
        _class: JClass,
        handle: jlong,
        saved: JString,
        now_ms: jlong,
    ) {
        if handle == 0 {
            return;
        }
        let saved = get_string(&mut env, &saved);
        let m = unsafe { &*(handle as *const Mutex<Session>) };
        let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| match m.lock() {
            Ok(mut s) => {
                s.load_nm(&saved, now_ms);
            }
            Err(p) => {
                p.into_inner().load_nm(&saved, now_ms);
            }
        }));
    }

    #[no_mangle]
    pub extern "system" fn Java_com_sorastone_game_NativeCore_nativeSaveNm(
        mut env: JNIEnv,
        _class: JClass,
        handle: jlong,
    ) -> jstring {
        if handle == 0 {
            return make(&mut env, "");
        }
        let m = unsafe { &*(handle as *const Mutex<Session>) };
        let out = m.lock().map(|s| s.save_nm()).unwrap_or_default();
        make(&mut env, &out)
    }

    #[no_mangle]
    pub extern "system" fn Java_com_sorastone_game_NativeCore_nativeLoadChess(
        mut env: JNIEnv,
        _class: JClass,
        handle: jlong,
        saved: JString,
    ) {
        if handle == 0 {
            return;
        }
        let saved = get_string(&mut env, &saved);
        let m = unsafe { &*(handle as *const Mutex<Session>) };
        let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| match m.lock() {
            Ok(mut s) => {
                s.load_chess(&saved);
            }
            Err(p) => {
                p.into_inner().load_chess(&saved);
            }
        }));
    }

    #[no_mangle]
    pub extern "system" fn Java_com_sorastone_game_NativeCore_nativeSaveChess(
        mut env: JNIEnv,
        _class: JClass,
        handle: jlong,
    ) -> jstring {
        if handle == 0 {
            return make(&mut env, "");
        }
        let m = unsafe { &*(handle as *const Mutex<Session>) };
        let out = m.lock().map(|s| s.save_chess()).unwrap_or_default();
        make(&mut env, &out)
    }

    #[no_mangle]
    pub extern "system" fn Java_com_sorastone_game_NativeCore_nativeLoadAero(
        mut env: JNIEnv,
        _class: JClass,
        handle: jlong,
        saved: JString,
    ) {
        if handle == 0 {
            return;
        }
        let saved = get_string(&mut env, &saved);
        let m = unsafe { &*(handle as *const Mutex<Session>) };
        let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| match m.lock() {
            Ok(mut s) => {
                s.load_aero(&saved);
            }
            Err(p) => {
                p.into_inner().load_aero(&saved);
            }
        }));
    }

    #[no_mangle]
    pub extern "system" fn Java_com_sorastone_game_NativeCore_nativeSaveAero(
        mut env: JNIEnv,
        _class: JClass,
        handle: jlong,
    ) -> jstring {
        if handle == 0 {
            return make(&mut env, "");
        }
        let m = unsafe { &*(handle as *const Mutex<Session>) };
        let out = m.lock().map(|s| s.save_aero()).unwrap_or_default();
        make(&mut env, &out)
    }

    /// Light per-frame flight step: returns only the small run view (no profile / catalog JSON).
    #[no_mangle]
    pub extern "system" fn Java_com_sorastone_game_NativeCore_nativeAeroStep(
        mut env: JNIEnv,
        _class: JClass,
        handle: jlong,
        dt_ms: jni::sys::jint,
        flap: jni::sys::jboolean,
        active: jni::sys::jboolean,
        target: jni::sys::jfloat,
    ) -> jstring {
        if handle == 0 {
            return make(&mut env, "{}");
        }
        let m = unsafe { &*(handle as *const Mutex<Session>) };
        let out = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| match m.lock() {
            Ok(mut s) => s.aero_step(dt_ms as f64 / 1000.0, flap != 0, active != 0, target as f64),
            Err(p) => p.into_inner().aero_step(
                dt_ms as f64 / 1000.0,
                flap != 0,
                active != 0,
                target as f64,
            ),
        }))
        .unwrap_or_else(|_| "{}".to_string());
        make(&mut env, &out)
    }

    /// Bot search. Static (no session lock) so Kotlin can run it on a worker thread without freezing the UI.
    #[no_mangle]
    pub extern "system" fn Java_com_sorastone_game_NativeCore_nativeChessBot(
        mut env: JNIEnv,
        _class: JClass,
        fen: JString,
        level: jni::sys::jint,
        seed: jlong,
    ) -> jstring {
        let fen = get_string(&mut env, &fen);
        let mv = std::panic::catch_unwind(|| {
            crate::games::chess::bot::choose(&fen, level.clamp(0, 4) as u8, seed as u32)
        })
        .ok()
        .flatten()
        .unwrap_or_default();
        make(&mut env, &mv)
    }

    #[no_mangle]
    pub extern "system" fn Java_com_sorastone_game_NativeCore_nativeLoadX(
        mut env: JNIEnv,
        _class: JClass,
        handle: jlong,
        name: JString,
        saved: JString,
    ) {
        if handle == 0 {
            return;
        }
        let name = get_string(&mut env, &name);
        let saved = get_string(&mut env, &saved);
        let m = unsafe { &*(handle as *const Mutex<Session>) };
        let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| match m.lock() {
            Ok(mut s) => {
                s.load_x(&name, &saved);
            }
            Err(p) => {
                p.into_inner().load_x(&name, &saved);
            }
        }));
    }

    #[no_mangle]
    pub extern "system" fn Java_com_sorastone_game_NativeCore_nativeSaveX(
        mut env: JNIEnv,
        _class: JClass,
        handle: jlong,
        name: JString,
    ) -> jstring {
        if handle == 0 {
            return make(&mut env, "");
        }
        let name = get_string(&mut env, &name);
        let m = unsafe { &*(handle as *const Mutex<Session>) };
        let out = m.lock().map(|s| s.save_x(&name)).unwrap_or_default();
        make(&mut env, &out)
    }

    /// Light per-frame step for Bottle Flip / Gravity Flip.
    #[no_mangle]
    pub extern "system" fn Java_com_sorastone_game_NativeCore_nativeSim(
        mut env: JNIEnv,
        _class: JClass,
        handle: jlong,
        game: JString,
        dt_ms: jni::sys::jint,
        arg: JString,
    ) -> jstring {
        if handle == 0 {
            return make(&mut env, "{}");
        }
        let game = get_string(&mut env, &game);
        let arg = get_string(&mut env, &arg);
        let m = unsafe { &*(handle as *const Mutex<Session>) };
        let dt = dt_ms as f64 / 1000.0;
        let out = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| match m.lock() {
            Ok(mut s) => s.sim_step(&game, dt, &arg),
            Err(p) => p.into_inner().sim_step(&game, dt, &arg),
        }))
        .unwrap_or_else(|_| "{}".to_string());
        make(&mut env, &out)
    }

    #[no_mangle]
    pub extern "system" fn Java_com_sorastone_game_NativeCore_nativeDestroy(
        _env: JNIEnv,
        _class: JClass,
        handle: jlong,
    ) {
        if handle != 0 {
            unsafe { drop(Box::from_raw(handle as *mut Mutex<Session>)) };
        }
    }

    #[no_mangle]
    pub extern "system" fn Java_com_sorastone_game_NativeCore_nativeCatalog(
        env: JNIEnv,
        _class: JClass,
    ) -> jstring {
        let mut env = env;
        let raw = crate::catalog::catalog().raw.to_string();
        make(&mut env, &raw)
    }
}

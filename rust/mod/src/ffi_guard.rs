//! A panic leaving an `extern "system"` fn aborts the JVM; exports run through `run` instead.

use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::atomic::{AtomicBool, Ordering};

use rosttasse::JNIEnv;

static POISONED: AtomicBool = AtomicBool::new(false);

const EXCEPTION_CLASS: &str = "java/lang/IllegalStateException";

/// On panic: poison, throw IllegalStateException, return `fallback`; poisoned calls skip `body`.
/// Callers pass `env.unsafe_clone()`; the clone is only touched after `body` is done with the original.
pub fn run<'local, T>(
    mut env: JNIEnv<'local>,
    name: &str,
    fallback: T,
    body: impl FnOnce() -> T,
) -> T {
    match guarded(&POISONED, body) {
        Ok(value) => value,
        Err(first) => {
            let msg = if first {
                format!("ferrite native panicked in {name}; native disabled for this session")
            } else {
                format!("ferrite native disabled after an earlier panic; skipped {name}")
            };
            let _ = env.throw_new(EXCEPTION_CLASS, msg);
            fallback
        }
    }
}

fn guarded<T>(poisoned: &AtomicBool, body: impl FnOnce() -> T) -> Result<T, bool> {
    if poisoned.load(Ordering::Relaxed) {
        return Err(false);
    }
    catch_unwind(AssertUnwindSafe(body)).map_err(|_| {
        poisoned.store(true, Ordering::Relaxed);
        true
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn passes_value_through() {
        let flag = AtomicBool::new(false);
        assert_eq!(guarded(&flag, || 7), Ok(7));
        assert!(!flag.load(Ordering::Relaxed));
    }

    #[test]
    fn panic_poisons_and_later_calls_skip_the_body() {
        let flag = AtomicBool::new(false);
        let r: Result<i32, bool> = guarded(&flag, || {
            let v: Vec<i32> = Vec::new();
            v[std::hint::black_box(3)]
        });
        assert_eq!(r, Err(true));
        assert!(flag.load(Ordering::Relaxed));
        let mut ran = false;
        assert_eq!(guarded(&flag, || ran = true), Err(false));
        assert!(!ran);
    }
}

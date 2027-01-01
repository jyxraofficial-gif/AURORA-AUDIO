use std::sync::{
    atomic::{AtomicU64, Ordering},
    Condvar, Mutex,
};
use std::time::Duration;

#[derive(Debug, Default)]
pub(crate) struct MediaWake {
    generation: AtomicU64,
    wait_lock: Mutex<()>,
    changed: Condvar,
}

impl MediaWake {
    pub(crate) fn generation(&self) -> u64 {
        self.generation.load(Ordering::Acquire)
    }

    pub(crate) fn notify_one(&self) -> u64 {
        self.notify(false)
    }

    pub(crate) fn notify_all(&self) -> u64 {
        self.notify(true)
    }

    fn notify(&self, all: bool) -> u64 {
        let _guard = self
            .wait_lock
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        let generation = self
            .generation
            .fetch_add(1, Ordering::Release)
            .wrapping_add(1);
        if all {
            self.changed.notify_all();
        } else {
            self.changed.notify_one();
        }
        generation
    }

    pub(crate) fn wait_for_change(&self, after: u64, timeout: Duration) -> u64 {
        let guard = self
            .wait_lock
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        if self.generation() == after {
            let _ = self
                .changed
                .wait_timeout_while(guard, timeout, |_| self.generation() == after)
                .unwrap_or_else(|poisoned| poisoned.into_inner());
        }
        self.generation()
    }
}

#[cfg(test)]
mod tests {
    use super::MediaWake;
    use std::{
        sync::Arc,
        thread,
        time::{Duration, Instant},
    };

    #[test]
    fn notification_before_wait_is_observed_without_timeout() {
        let wake = MediaWake::default();
        let before = wake.generation();
        let after = wake.notify_one();
        let started = Instant::now();

        assert_eq!(wake.wait_for_change(before, Duration::from_secs(1)), after);
        assert!(started.elapsed() < Duration::from_millis(100));
    }

    #[test]
    fn concurrent_notifications_advance_generation_without_lost_writes() {
        const THREADS: usize = 8;
        const NOTIFICATIONS: usize = 1_000;
        let wake = Arc::new(MediaWake::default());
        let threads: Vec<_> = (0..THREADS)
            .map(|_| {
                let wake = wake.clone();
                thread::spawn(move || {
                    for _ in 0..NOTIFICATIONS {
                        wake.notify_one();
                    }
                })
            })
            .collect();

        for thread in threads {
            thread.join().unwrap();
        }

        assert_eq!(wake.generation(), (THREADS * NOTIFICATIONS) as u64);
    }

    #[test]
    fn waiter_is_released_by_notification() {
        let wake = Arc::new(MediaWake::default());
        let before = wake.generation();
        let waiter = {
            let wake = wake.clone();
            thread::spawn(move || wake.wait_for_change(before, Duration::from_secs(1)))
        };

        thread::sleep(Duration::from_millis(10));
        let after = wake.notify_all();

        assert_eq!(waiter.join().unwrap(), after);
    }
}

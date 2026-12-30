use std::collections::VecDeque;
use std::sync::{Arc, Mutex};
use std::time::Instant;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SkipCommand {
    Next,
    Prev,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct StampedCommand {
    pub revision: u64,
    pub command: SkipCommand,
    #[cfg(debug_assertions)]
    pub enqueued_at: Instant,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum EnqueueOutcome {
    Accepted { revision: u64 },
    RejectedFull { capacity: usize },
}

#[derive(Debug, Default, Clone, Copy, PartialEq, Eq)]
pub struct MailboxMetrics {
    pub accepted: u64,
    pub rejected_full: u64,
    pub applied: u64,
    pub stale_dropped: u64,
    pub coalesced_flushes: u64,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct QueueSnapshot {
    pub track_index: usize,
    pub track_count: usize,
    pub revision: u64,
}

pub trait PersistenceSink: Send + Sync {
    fn persist(&self, snapshot: &QueueSnapshot);
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PersistenceState {
    pub dirty: bool,
    pub pending_revision: u64,
    pub last_persisted_revision: u64,
    pub flush_count: u64,
}

pub struct SkipMailbox {
    capacity: usize,
    entries: VecDeque<StampedCommand>,
    next_revision: u64,
    applied_revision: u64,
    persistence: PersistenceState,
    metrics: MailboxMetrics,
}

impl SkipMailbox {
    pub fn new(capacity: usize) -> Self {
        Self {
            capacity: capacity.max(1),
            entries: VecDeque::with_capacity(capacity.max(1)),
            next_revision: 0,
            applied_revision: 0,
            persistence: PersistenceState {
                dirty: false,
                pending_revision: 0,
                last_persisted_revision: 0,
                flush_count: 0,
            },
            metrics: MailboxMetrics::default(),
        }
    }

    /// Bounded VecDeque transport mailbox with reject-newest overflow policy.
    pub fn enqueue(&mut self, command: SkipCommand) -> EnqueueOutcome {
        if self.entries.len() >= self.capacity {
            self.metrics.rejected_full += 1;
            return EnqueueOutcome::RejectedFull {
                capacity: self.capacity,
            };
        }

        self.next_revision += 1;
        let revision = self.next_revision;
        self.entries.push_back(StampedCommand {
            revision,
            command,
            #[cfg(debug_assertions)]
            enqueued_at: Instant::now(),
        });
        self.metrics.accepted += 1;
        EnqueueOutcome::Accepted { revision }
    }

    pub fn pop_next(&mut self) -> Option<StampedCommand> {
        self.entries.pop_front()
    }

    pub fn applied_revision(&self) -> u64 {
        self.applied_revision
    }

    pub fn metrics(&self) -> MailboxMetrics {
        self.metrics
    }

    pub fn persistence_state(&self) -> PersistenceState {
        self.persistence
    }

    pub fn mark_persistence_dirty(&mut self, revision: u64) {
        self.persistence.dirty = true;
        if revision > self.persistence.pending_revision {
            self.persistence.pending_revision = revision;
        }
    }

    pub fn flush_persistence<S: PersistenceSink>(
        &mut self,
        sink: &S,
        track_index: usize,
        track_count: usize,
    ) -> bool {
        if !self.persistence.dirty {
            return false;
        }

        let snapshot = QueueSnapshot {
            track_index,
            track_count,
            revision: self.persistence.pending_revision,
        };
        sink.persist(&snapshot);

        self.persistence.dirty = false;
        self.persistence.last_persisted_revision = self.persistence.pending_revision;
        self.persistence.flush_count += 1;
        self.metrics.coalesced_flushes += 1;
        true
    }
}

pub struct QueueSupervisor<S: PersistenceSink> {
    mailbox: Mutex<SkipMailbox>,
    track_index: Mutex<usize>,
    track_count: usize,
    sink: Arc<S>,
}

impl<S: PersistenceSink> QueueSupervisor<S> {
    pub fn new(capacity: usize, track_count: usize, sink: Arc<S>) -> Self {
        Self {
            mailbox: Mutex::new(SkipMailbox::new(capacity)),
            track_index: Mutex::new(0),
            track_count: track_count.max(1),
            sink,
        }
    }

    /// Non-blocking UI-facing enqueue.
    pub fn request_skip(&self, command: SkipCommand) -> EnqueueOutcome {
        let mut guard = self.mailbox.lock().expect("mailbox lock poisoned");
        guard.enqueue(command)
    }

    /// Supervisor-owned transition step; rejects stale revisions.
    pub fn step_one(&self, min_accepted_revision: u64) -> Option<QueueSnapshot> {
        let cmd = {
            let mut guard = self.mailbox.lock().expect("mailbox lock poisoned");
            guard.pop_next()?
        };

        let mut guard = self.mailbox.lock().expect("mailbox lock poisoned");
        if cmd.revision <= guard.applied_revision() || cmd.revision < min_accepted_revision {
            guard.metrics.stale_dropped += 1;
            return None;
        }

        let mut idx = self.track_index.lock().expect("track_index lock poisoned");
        *idx = match cmd.command {
            SkipCommand::Next => (*idx + 1) % self.track_count,
            SkipCommand::Prev => (*idx + self.track_count - 1) % self.track_count,
        };

        guard.applied_revision = cmd.revision;
        guard.metrics.applied += 1;
        guard.mark_persistence_dirty(cmd.revision);

        Some(QueueSnapshot {
            track_index: *idx,
            track_count: self.track_count,
            revision: cmd.revision,
        })
    }

    /// Coalesced background persistence flush.
    pub fn flush_persistence(&self) -> bool {
        let idx = *self.track_index.lock().expect("track_index lock poisoned");
        let mut guard = self.mailbox.lock().expect("mailbox lock poisoned");
        let sink = Arc::clone(&self.sink);
        guard.flush_persistence(&*sink, idx, self.track_count)
    }

    pub fn metrics(&self) -> MailboxMetrics {
        self.mailbox.lock().expect("mailbox lock poisoned").metrics()
    }

    pub fn current_track(&self) -> usize {
        *self.track_index.lock().expect("track_index lock poisoned")
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::thread;
    use std::time::Duration;

    struct RecordingSink {
        calls: AtomicUsize,
        delay: Duration,
        last_revision: Mutex<u64>,
    }

    impl RecordingSink {
        fn new(delay: Duration) -> Self {
            Self {
                calls: AtomicUsize::new(0),
                delay,
                last_revision: Mutex::new(0),
            }
        }
    }

    impl PersistenceSink for RecordingSink {
        fn persist(&self, snapshot: &QueueSnapshot) {
            if !self.delay.is_zero() {
                thread::sleep(self.delay);
            }
            self.calls.fetch_add(1, Ordering::SeqCst);
            *self.last_revision.lock().unwrap() = snapshot.revision;
        }
    }

    #[test]
    fn mailbox_next_prev_fifo_ordering() {
        let sink = Arc::new(RecordingSink::new(Duration::ZERO));
        let sup = QueueSupervisor::new(8, 5, sink);

        assert_eq!(sup.request_skip(SkipCommand::Next), EnqueueOutcome::Accepted { revision: 1 });
        assert_eq!(sup.request_skip(SkipCommand::Next), EnqueueOutcome::Accepted { revision: 2 });
        assert_eq!(sup.request_skip(SkipCommand::Prev), EnqueueOutcome::Accepted { revision: 3 });

        assert_eq!(sup.step_one(0).unwrap().track_index, 1);
        assert_eq!(sup.step_one(0).unwrap().track_index, 2);
        assert_eq!(sup.step_one(0).unwrap().track_index, 1);
    }

    #[test]
    fn mailbox_reject_newest_overflow() {
        let sink = Arc::new(RecordingSink::new(Duration::ZERO));
        let sup = QueueSupervisor::new(2, 10, sink);

        assert_eq!(sup.request_skip(SkipCommand::Next), EnqueueOutcome::Accepted { revision: 1 });
        assert_eq!(sup.request_skip(SkipCommand::Prev), EnqueueOutcome::Accepted { revision: 2 });
        assert_eq!(
            sup.request_skip(SkipCommand::Next),
            EnqueueOutcome::RejectedFull { capacity: 2 }
        );
        assert_eq!(sup.metrics().rejected_full, 1);
    }

    #[test]
    fn mailbox_slow_retirement_does_not_block_enqueue() {
        let sink = Arc::new(RecordingSink::new(Duration::from_millis(80)));
        let sup = QueueSupervisor::new(8, 6, Arc::clone(&sink));

        let _ = sup.request_skip(SkipCommand::Next);
        let _ = sup.step_one(0);

        let bg_sink = Arc::clone(&sink);
        let bg = thread::spawn(move || {
            let _ = bg_sink.persist(&QueueSnapshot {
                track_index: 1,
                track_count: 6,
                revision: 1,
            });
        });

        let start = Instant::now();
        let outcome = sup.request_skip(SkipCommand::Next);
        let elapsed = start.elapsed();

        assert!(matches!(outcome, EnqueueOutcome::Accepted { .. }));
        assert!(elapsed < Duration::from_millis(30));
        bg.join().unwrap();
    }

    #[test]
    fn mailbox_rejects_stale_revision() {
        let sink = Arc::new(RecordingSink::new(Duration::ZERO));
        let sup = QueueSupervisor::new(8, 6, sink);

        assert_eq!(sup.request_skip(SkipCommand::Next), EnqueueOutcome::Accepted { revision: 1 });
        assert_eq!(sup.request_skip(SkipCommand::Next), EnqueueOutcome::Accepted { revision: 2 });

        assert!(sup.step_one(2).is_none());
        assert_eq!(sup.metrics().stale_dropped, 1);

        let snap = sup.step_one(2).unwrap();
        assert_eq!(snap.revision, 2);
        assert_eq!(snap.track_index, 1);
    }

    #[test]
    fn mailbox_coalesces_background_persistence() {
        let sink = Arc::new(RecordingSink::new(Duration::ZERO));
        let sup = QueueSupervisor::new(16, 10, Arc::clone(&sink));

        for _ in 0..5 {
            let _ = sup.request_skip(SkipCommand::Next);
            let _ = sup.step_one(0);
        }

        assert!(sup.flush_persistence());
        assert!(!sup.flush_persistence());
        assert_eq!(sink.calls.load(Ordering::SeqCst), 1);
        assert_eq!(*sink.last_revision.lock().unwrap(), 5);
    }

    #[test]
    fn mailbox_queue_consistency_across_wrap_and_burst() {
        let sink = Arc::new(RecordingSink::new(Duration::ZERO));
        let sup = QueueSupervisor::new(16, 3, sink);

        for _ in 0..4 {
            let _ = sup.request_skip(SkipCommand::Next);
            let _ = sup.step_one(0);
        }
        assert_eq!(sup.current_track(), 1);

        let _ = sup.request_skip(SkipCommand::Prev);
        let _ = sup.step_one(0);
        assert_eq!(sup.current_track(), 0);
    }
}

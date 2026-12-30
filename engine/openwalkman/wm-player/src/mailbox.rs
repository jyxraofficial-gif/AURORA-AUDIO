use std::collections::VecDeque;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, TryLockError};
#[cfg(debug_assertions)]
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
    Contended,
}

#[derive(Debug, Default, Clone, Copy, PartialEq, Eq)]
pub struct MailboxMetrics {
    pub accepted: u64,
    pub rejected_full: u64,
    pub contended: u64,
    pub applied: u64,
    pub stale_dropped: u64,
    pub coalesced_flushes: u64,
    pub failed_flushes: u64,
    pub lock_poison_recoveries: u64,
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
    pub in_flight: bool,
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
        let cap = capacity.max(1);
        Self {
            capacity: cap,
            entries: VecDeque::with_capacity(cap),
            next_revision: 0,
            applied_revision: 0,
            persistence: PersistenceState {
                dirty: false,
                in_flight: false,
                pending_revision: 0,
                last_persisted_revision: 0,
                flush_count: 0,
            },
            metrics: MailboxMetrics::default(),
        }
    }

    pub fn applied_revision(&self) -> u64 {
        self.applied_revision
    }

    pub fn metrics(&self) -> MailboxMetrics {
        self.metrics
    }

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

    pub fn mark_persistence_dirty(&mut self, revision: u64) {
        self.persistence.dirty = true;
        if revision > self.persistence.pending_revision {
            self.persistence.pending_revision = revision;
        }
    }

    pub fn begin_flush(
        &mut self,
        track_index: usize,
        track_count: usize,
    ) -> Option<QueueSnapshot> {
        if !self.persistence.dirty || self.persistence.in_flight {
            return None;
        }

        self.persistence.dirty = false;
        self.persistence.in_flight = true;

        Some(QueueSnapshot {
            track_index,
            track_count,
            revision: self.persistence.pending_revision,
        })
    }

    pub fn finish_flush(&mut self, flushed_revision: u64) {
        self.persistence.in_flight = false;
        if flushed_revision > self.persistence.last_persisted_revision {
            self.persistence.last_persisted_revision = flushed_revision;
        }
        self.persistence.flush_count += 1;
        self.metrics.coalesced_flushes += 1;
    }

    pub fn abort_flush(&mut self, flushed_revision: u64) {
        self.persistence.in_flight = false;
        if flushed_revision > self.persistence.pending_revision {
            self.persistence.pending_revision = flushed_revision;
        }
        self.persistence.dirty = true;
        self.metrics.failed_flushes += 1;
    }
}

struct SupervisorState {
    mailbox: SkipMailbox,
    track_index: usize,
}

pub struct QueueSupervisor<S: PersistenceSink> {
    state: Mutex<SupervisorState>,
    track_count: usize,
    sink: Arc<S>,
    published_track_index: AtomicU64,
    published_applied_revision: AtomicU64,
    poison_recoveries: AtomicU64,
    contended_locks: AtomicU64,
}

impl<S: PersistenceSink> QueueSupervisor<S> {
    pub fn new(capacity: usize, track_count: usize, sink: Arc<S>) -> Self {
        let count = track_count.max(1);
        Self {
            state: Mutex::new(SupervisorState {
                mailbox: SkipMailbox::new(capacity),
                track_index: 0,
            }),
            track_count: count,
            sink,
            published_track_index: AtomicU64::new(0),
            published_applied_revision: AtomicU64::new(0),
            poison_recoveries: AtomicU64::new(0),
            contended_locks: AtomicU64::new(0),
        }
    }

    fn lock_state(&self) -> std::sync::MutexGuard<'_, SupervisorState> {
        match self.state.lock() {
            Ok(guard) => guard,
            Err(poisoned) => {
                self.poison_recoveries.fetch_add(1, Ordering::Relaxed);
                poisoned.into_inner()
            }
        }
    }

    pub fn request_skip(&self, command: SkipCommand) -> EnqueueOutcome {
        let mut guard = self.lock_state();
        guard.mailbox.enqueue(command)
    }

    pub fn try_request_skip(&self, command: SkipCommand) -> EnqueueOutcome {
        match self.state.try_lock() {
            Ok(mut guard) => guard.mailbox.enqueue(command),
            Err(TryLockError::Poisoned(poisoned)) => {
                self.poison_recoveries.fetch_add(1, Ordering::Relaxed);
                let mut guard = poisoned.into_inner();
                guard.mailbox.enqueue(command)
            }
            Err(TryLockError::WouldBlock) => {
                self.contended_locks.fetch_add(1, Ordering::Relaxed);
                EnqueueOutcome::Contended
            }
        }
    }

    pub fn step_one(&self, min_accepted_revision: u64) -> Option<QueueSnapshot> {
        let (snapshot, track_idx, applied_rev) = {
            let mut guard = self.lock_state();
            let cmd = guard.mailbox.pop_next()?;

            if cmd.revision <= guard.mailbox.applied_revision()
                || cmd.revision < min_accepted_revision
            {
                guard.mailbox.metrics.stale_dropped += 1;
                return None;
            }

            let next_idx = match cmd.command {
                SkipCommand::Next => (guard.track_index + 1) % self.track_count,
                SkipCommand::Prev => {
                    (guard.track_index + self.track_count - 1) % self.track_count
                }
            };

            guard.track_index = next_idx;
            guard.mailbox.applied_revision = cmd.revision;
            guard.mailbox.metrics.applied += 1;
            guard.mailbox.mark_persistence_dirty(cmd.revision);

            let snap = QueueSnapshot {
                track_index: next_idx,
                track_count: self.track_count,
                revision: cmd.revision,
            };
            (snap.clone(), next_idx as u64, cmd.revision)
        };

        self.published_track_index
            .store(track_idx, Ordering::Release);
        self.published_applied_revision
            .store(applied_rev, Ordering::Release);

        Some(snapshot)
    }

    pub fn flush_persistence(&self) -> bool {
        let snapshot = {
            let mut guard = self.lock_state();
            let idx = guard.track_index;
            guard.mailbox.begin_flush(idx, self.track_count)
        };

        let Some(snapshot) = snapshot else {
            return false;
        };

        let sink = Arc::clone(&self.sink);
        let flushed_rev = snapshot.revision;
        let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            sink.persist(&snapshot);
        }));

        let mut guard = self.lock_state();
        match result {
            Ok(()) => guard.mailbox.finish_flush(flushed_rev),
            Err(_) => guard.mailbox.abort_flush(flushed_rev),
        }

        true
    }

    pub fn metrics(&self) -> MailboxMetrics {
        let guard = self.lock_state();
        let mut metrics = guard.mailbox.metrics();
        metrics.lock_poison_recoveries = self.poison_recoveries.load(Ordering::Acquire);
        metrics.contended = metrics
            .contended
            .saturating_add(self.contended_locks.load(Ordering::Acquire));
        metrics
    }

    pub fn current_track(&self) -> usize {
        self.published_track_index.load(Ordering::Acquire) as usize
    }

    pub fn applied_revision(&self) -> u64 {
        self.published_applied_revision.load(Ordering::Acquire)
    }
}


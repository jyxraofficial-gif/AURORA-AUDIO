#[cfg(test)]
use std::sync::{Arc, Mutex};
#[cfg(test)]
use wm_player::mailbox::{PersistenceSink, QueueSnapshot};

#[derive(Clone, Default)]
#[cfg(test)]
pub(crate) struct CoalescedSnapshotSink {
    latest: Arc<Mutex<Option<QueueSnapshot>>>,
}

#[cfg(test)]
impl CoalescedSnapshotSink {
    pub(crate) fn take_latest(&self) -> Option<QueueSnapshot> {
        let mut slot = match self.latest.lock() {
            Ok(guard) => guard,
            Err(poisoned) => poisoned.into_inner(),
        };
        slot.take()
    }

    #[allow(dead_code)]
    pub(crate) fn peek_revision(&self) -> Option<u64> {
        let slot = match self.latest.lock() {
            Ok(guard) => guard,
            Err(poisoned) => poisoned.into_inner(),
        };
        slot.as_ref().map(|s| s.revision)
    }
}

#[cfg(test)]
impl PersistenceSink for CoalescedSnapshotSink {
    fn persist(&self, snapshot: &QueueSnapshot) {
        let mut slot = match self.latest.lock() {
            Ok(guard) => guard,
            Err(poisoned) => poisoned.into_inner(),
        };
        let replace = slot
            .as_ref()
            .is_none_or(|prev| snapshot.revision >= prev.revision);
        if replace {
            *slot = Some(snapshot.clone());
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn snap(revision: u64) -> QueueSnapshot {
        QueueSnapshot {
            track_index: 0,
            track_count: 0,
            revision,
        }
    }

    #[test]
    fn monotonic_gating_and_take_clears_slot() {
        let sink = CoalescedSnapshotSink::default();
        sink.persist(&snap(2));
        sink.persist(&snap(5));
        sink.persist(&snap(3));

        let taken = sink.take_latest().expect("expected snapshot");
        assert_eq!(taken.revision, 5);
        assert!(sink.take_latest().is_none());
    }

    #[test]
    fn recovers_from_mutex_poison() {
        let sink = CoalescedSnapshotSink::default();
        let arc = sink.latest.clone();
        let _ = std::thread::spawn(move || {
            let _g = arc.lock().unwrap();
            panic!("simulated writer panic");
        })
        .join();

        sink.persist(&snap(9));
        assert_eq!(sink.take_latest().map(|s| s.revision), Some(9));
    }
}

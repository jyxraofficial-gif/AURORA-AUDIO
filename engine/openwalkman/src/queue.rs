use std::collections::HashSet;

use serde_json::{json, Value};

/// Track identifiers are opaque indices into the host's local file catalog.
/// Maintain a canonical list so disabling shuffle never loses edits.
#[derive(Default)]
pub struct Queue {
    order: Vec<u32>,
    original: Vec<u32>,
    current: usize,
    shuffled: bool,
    repeat: u8,
    random: u32,
}
impl Queue {
    fn track(&self) -> Option<u32> {
        self.order.get(self.current).copied()
    }
    fn select(&mut self, id: u32) {
        if let Some(i) = self.order.iter().position(|&item| item == id) {
            self.current = i;
        }
    }
    fn shuffle(&mut self) {
        if self.order.len() < 2 {
            return;
        }
        self.order.swap(0, self.current);
        self.current = 0;
        for i in (2..self.order.len()).rev() {
            self.random ^= self.random << 13;
            self.random ^= self.random >> 17;
            self.random ^= self.random << 5;
            self.order.swap(i, 1 + self.random as usize % i);
        }
    }
    pub fn update(&mut self, msg: &Value) -> Value {
        self.update_inner(msg, false)
    }
    pub fn update_state(&mut self, msg: &Value) -> Value {
        self.update_inner(msg, true)
    }
    fn update_inner(&mut self, msg: &Value, compact: bool) -> Value {
        let id = msg["id"].as_u64().unwrap_or(u32::MAX as u64) as u32;
        let mut stop = false;
        let mut restart = false;
        let mut full_snapshot = !compact;
        let op = msg["op"].as_str().unwrap_or("");
        match op {
            "load" | "restore" => {
                full_snapshot = true;
                let ids = |key: &str| -> Vec<u32> {
                    msg[key]
                        .as_array()
                        .into_iter()
                        .flatten()
                        .filter_map(|x| x.as_u64().map(|v| v as u32))
                        .collect()
                };
                self.original = ids("items");
                self.order = self.original.clone();
                self.current = 0;
                if op == "restore" {
                    self.random = (msg["seed"].as_u64().unwrap_or(1) as u32).max(1);
                    self.repeat = msg["repeat"].as_u64().unwrap_or(0).min(2) as u8;
                    self.shuffled = msg["shuffled"] == true;
                    let mut a = self.order.clone();
                    let mut b = ids("order");
                    let order = b.clone();
                    a.sort_unstable();
                    b.sort_unstable();
                    if a == b {
                        self.order = order;
                    }
                }
                self.select(id);
                if op == "load" && self.shuffled {
                    self.shuffle();
                }
            }
            "select" => self.select(id),
            "repeat" => self.repeat = (self.repeat + 1) % 3,
            "shuffle" => {
                full_snapshot = true;
                self.shuffled = !self.shuffled;
                if self.shuffled {
                    self.shuffle();
                } else if let Some(track) = self.track() {
                    self.order = self.original.clone();
                    self.select(track);
                }
            }
            "end" if self.repeat == 2 => restart = true,
            "next" | "end" if !self.order.is_empty() => {
                if self.current + 1 == self.order.len() {
                    stop = op == "end" && self.repeat == 0;
                    if !stop {
                        if self.shuffled && self.order.len() > 2 {
                            full_snapshot = true;
                            self.shuffle();
                            self.order.rotate_left(1);
                        }
                        self.current = 0;
                    }
                } else {
                    self.current += 1;
                }
            }
            "prev" if !self.order.is_empty() => {
                if msg["seconds"].as_f64().unwrap_or(0.) > 3. {
                    restart = true;
                } else {
                    self.current = (self.current + self.order.len() - 1) % self.order.len();
                }
            }
            "remove" | "playNext" | "append" if self.track() != Some(id) => {
                full_snapshot = true;
                let track = self.track();
                self.order.retain(|&x| x != id);
                self.original.retain(|&x| x != id);
                if let Some(t) = track {
                    self.select(t);
                }
                for list in [&mut self.order, &mut self.original] {
                    if op == "playNext" {
                        let pos = list
                            .iter()
                            .position(|&x| Some(x) == track)
                            .map_or(0, |i| i + 1);
                        list.insert(pos, id);
                    } else if op == "append" {
                        list.push(id);
                    }
                }
            }
            "playNextMany" | "appendMany" => {
                full_snapshot = true;
                if let Some(track) = self.track() {
                    let requested_ids: Vec<u32> = msg["ids"]
                        .as_array()
                        .into_iter()
                        .flatten()
                        .filter_map(Value::as_u64)
                        .filter_map(|value| u32::try_from(value).ok())
                        .collect();
                    let play_next = op == "playNextMany";
                    if play_next {
                        let mut seen = HashSet::new();
                        let ids: Vec<u32> = requested_ids
                            .into_iter()
                            .filter(|&new_id| new_id != track && seen.insert(new_id))
                            .collect();
                        let queued: HashSet<u32> = ids.iter().copied().collect();
                        self.order.retain(|&existing| !queued.contains(&existing));
                        self.original
                            .retain(|&existing| !queued.contains(&existing));
                        for list in [&mut self.order, &mut self.original] {
                            let pos = list
                                .iter()
                                .position(|&existing| existing == track)
                                .map_or(0, |index| index + 1);
                            list.splice(pos..pos, ids.iter().copied());
                        }
                    } else {
                        let mut seen = HashSet::new();
                        let mut ids: Vec<u32> = requested_ids
                            .into_iter()
                            .rev()
                            .filter(|&new_id| new_id != track && seen.insert(new_id))
                            .collect();
                        ids.reverse();
                        let queued: HashSet<u32> = ids.iter().copied().collect();
                        self.order.retain(|&existing| !queued.contains(&existing));
                        self.original
                            .retain(|&existing| !queued.contains(&existing));
                        self.order.extend(ids.iter().copied());
                        self.original.extend(ids);
                    }
                    self.select(track);
                }
            }
            "move" => {
                if let (Some(from), Some(to)) = (msg["from"].as_u64(), msg["to"].as_u64()) {
                    let (from, to) = (from as usize, to as usize);
                    if from < self.order.len() && to < self.order.len() && from != to {
                        full_snapshot = true;
                        let track = self.track();
                        let moved = self.order.remove(from);
                        self.order.insert(to, moved);
                        if !self.shuffled
                            && from < self.original.len()
                            && to < self.original.len()
                        {
                            let orig = self.original.remove(from);
                            self.original.insert(to, orig);
                        }
                        if let Some(t) = track {
                            self.select(t);
                        }
                    }
                }
            }
            "clear" => {
                full_snapshot = true;
                self.order = self.track().into_iter().collect();
                self.original = self.order.clone();
                self.current = 0;
            }
            _ => {}
        }
        if full_snapshot {
            json!({"order":self.order,"items":self.original,"id":self.track(),"index":self.current,
                "repeat":self.repeat,"shuffled":self.shuffled,"stop":stop,"restart":restart})
        } else {
            json!({"id":self.track(),"index":self.current,"repeat":self.repeat,
                "shuffled":self.shuffled,"stop":stop,"restart":restart})
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn queue() -> Queue {
        let mut q = Queue::default();
        q.update(&json!({"op":"restore","seed":4711,"items":[4,8,3,5],"id":8}));
        q
    }
    #[test]
    fn shuffle_is_reversible() {
        let mut q = queue();
        let old = q.order.clone();
        q.update(&json!({"op":"shuffle"}));
        assert_eq!(q.track(), Some(8));
        let mut seen = vec![8];
        for _ in 0..3 {
            q.update(&json!({"op":"next"}));
            seen.push(q.track().unwrap());
        }
        seen.sort_unstable();
        assert_eq!(seen, [3, 4, 5, 8]);
        let now = q.track();
        q.update(&json!({"op":"shuffle"}));
        assert_eq!(q.order, old);
        assert_eq!(q.track(), now);
    }
    #[test]
    fn end_modes_and_previous() {
        let mut q = queue();
        q.update(&json!({"op":"prev","seconds":4}));
        assert_eq!(q.track(), Some(8));
        q.update(&json!({"op":"select","id":5}));
        assert_eq!(q.update(&json!({"op":"end"}))["stop"], true);
        q.update(&json!({"op":"repeat"}));
        assert_eq!(q.update(&json!({"op":"end"}))["id"], 4);
        q.update(&json!({"op":"repeat"}));
        assert_eq!(q.update(&json!({"op":"end"}))["restart"], true);
        assert_eq!(q.update(&json!({"op":"next"}))["id"], 8);
    }
    #[test]
    fn edits_keep_current() {
        let mut q = queue();
        q.update(&json!({"op":"playNext","id":4}));
        assert_eq!(q.order, [8, 4, 3, 5]);
        q.update(&json!({"op":"remove","id":8}));
        assert_eq!(q.track(), Some(8));
        q.update(&json!({"op":"clear"}));
        assert_eq!(q.order, [8]);
    }
    #[test]
    fn state_updates_omit_unchanged_queue_snapshots() {
        let mut q = queue();
        let next = q.update_state(&json!({"op":"next"}));
        assert_eq!(next["id"], 3);
        assert!(next.get("order").is_none());
        assert!(next.get("items").is_none());

        let repeat = q.update_state(&json!({"op":"repeat"}));
        assert_eq!(repeat["repeat"], 1);
        assert!(repeat.get("order").is_none());

        let shuffle = q.update_state(&json!({"op":"shuffle"}));
        assert!(shuffle.get("order").is_some());
        assert!(shuffle.get("items").is_some());
    }
    #[test]
    fn batch_queue_edits_preserve_playlist_order_and_current_track() {
        let mut q = queue();
        let play_next = q.update(&json!({"op":"playNextMany","ids":[6,7]}));
        assert_eq!(q.order, [4, 8, 6, 7, 3, 5]);
        assert_eq!(q.original, [4, 8, 6, 7, 3, 5]);
        assert_eq!(play_next["id"], 8);

        let append = q.update(&json!({"op":"appendMany","ids":[9,10]}));
        assert_eq!(q.order, [4, 8, 6, 7, 3, 5, 9, 10]);
        assert_eq!(q.original, [4, 8, 6, 7, 3, 5, 9, 10]);
        assert_eq!(append["id"], 8);
    }
    #[test]
    fn move_reorders_and_preserves_playing_track() {
        let mut q = queue();
        // Initial order [4, 8, 3, 5], current track = 8 (index 1)
        let st = q.update(&json!({"op":"move","from":3,"to":0}));
        assert_eq!(q.order, [5, 4, 8, 3]);
        assert_eq!(q.original, [5, 4, 8, 3]);
        assert_eq!(st["id"], 8);
        assert_eq!(st["index"], 2);
        // Moving the currently playing track itself keeps it selected at its new index
        let st2 = q.update(&json!({"op":"move","from":2,"to":0}));
        assert_eq!(q.order, [8, 5, 4, 3]);
        assert_eq!(st2["id"], 8);
        assert_eq!(st2["index"], 0);
    }
}

use std::collections::HashMap;
use std::sync::{Mutex, MutexGuard, OnceLock};

pub const MAX_ACTIVE_OPERATIONS: usize = 32;
pub const MAX_RETAINED_OPERATIONS: usize = 64;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum OperationState {
    Running { cancel_requested: bool },
    Completed,
    Cancelled,
    TimedOut,
    CancelledBeforeStart,
}

impl OperationState {
    pub fn terminal(self) -> bool {
        !matches!(self, Self::Running { .. })
    }
}

#[derive(Debug, Clone)]
pub struct OperationRecord {
    pub state: OperationState,
    pub completed_steps: u32,
    pub sequence: u64,
    pub execution_started: bool,
}

#[derive(Debug, Default)]
pub struct OperationRegistry {
    pub records: HashMap<String, OperationRecord>,
    pub next_sequence: u64,
}

impl OperationRegistry {
    pub fn prune_terminal(&mut self) {
        let terminal_count = self
            .records
            .values()
            .filter(|record| record.state.terminal())
            .count();
        if terminal_count <= MAX_RETAINED_OPERATIONS {
            return;
        }
        let mut terminal: Vec<(u64, String)> = self
            .records
            .iter()
            .filter(|(_, record)| record.state.terminal())
            .map(|(id, record)| (record.sequence, id.clone()))
            .collect();
        terminal.sort_unstable();
        let remove_count = terminal_count - MAX_RETAINED_OPERATIONS;
        for (_, id) in terminal.into_iter().take(remove_count) {
            self.records.remove(&id);
        }
    }

    pub fn insert(&mut self, operation_id: String, state: OperationState) {
        self.next_sequence = self.next_sequence.saturating_add(1);
        self.records.insert(
            operation_id,
            OperationRecord {
                state,
                completed_steps: 0,
                sequence: self.next_sequence,
                execution_started: false,
            },
        );
        self.prune_terminal();
    }
}

fn operation_registry() -> &'static Mutex<OperationRegistry> {
    static REGISTRY: OnceLock<Mutex<OperationRegistry>> = OnceLock::new();
    REGISTRY.get_or_init(|| Mutex::new(OperationRegistry::default()))
}

pub fn registry_lock() -> MutexGuard<'static, OperationRegistry> {
    // A panic in one operation must not poison every later bridge call. The registry only
    // contains independently validated state, so recovering the guard is safer than aborting
    // the host process across an FFI boundary.
    operation_registry()
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
}

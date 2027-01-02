use crate::contracts::{CoreError, CoreErrorCode};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum WorkloadKind {
    Inference,
    ProjectBuild,
    Indexing,
    Backup,
    Restore,
    InteractiveUi,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ResourceBudget {
    pub memory_mib: u32,
    pub cpu_millicores: u32,
    pub concurrent_heavy_workloads: u8,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ResourceUse {
    pub memory_mib: u32,
    pub cpu_millicores: u32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SchedulerDecision {
    Admit,
    Queue,
    Reject,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AdmissionDecision {
    pub decision: SchedulerDecision,
    pub reason: String,
    pub queued: bool,
}

pub fn admit_workload(
    kind: WorkloadKind,
    requested: ResourceUse,
    active_heavy: u8,
    active_use: ResourceUse,
    budget: ResourceBudget,
) -> Result<AdmissionDecision, CoreError> {
    if budget.memory_mib == 0 || budget.cpu_millicores == 0 {
        return Err(CoreError::invalid_input("resource budget must be positive"));
    }
    if requested.memory_mib > budget.memory_mib || requested.cpu_millicores > budget.cpu_millicores
    {
        return Err(CoreError {
            code: CoreErrorCode::ResourceExhausted,
            message: "single workload exceeds the configured resource budget".into(),
            retryable: false,
        });
    }

    let is_interactive = kind == WorkloadKind::InteractiveUi;
    let projected_memory = active_use.memory_mib.saturating_add(requested.memory_mib);
    let projected_cpu = active_use
        .cpu_millicores
        .saturating_add(requested.cpu_millicores);
    let heavy_full = !is_interactive && active_heavy >= budget.concurrent_heavy_workloads;

    if projected_memory <= budget.memory_mib
        && projected_cpu <= budget.cpu_millicores
        && !heavy_full
    {
        return Ok(AdmissionDecision {
            decision: SchedulerDecision::Admit,
            reason: "within configured memory, CPU and concurrency budgets".into(),
            queued: false,
        });
    }

    if is_interactive {
        return Ok(AdmissionDecision {
            decision: SchedulerDecision::Admit,
            reason: "interactive UI work is never queued behind batch workloads".into(),
            queued: false,
        });
    }

    Ok(AdmissionDecision {
        decision: SchedulerDecision::Queue,
        reason: "resources are busy; workload remains pending for cooperative scheduling".into(),
        queued: true,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn budget() -> ResourceBudget {
        ResourceBudget {
            memory_mib: 1024,
            cpu_millicores: 2000,
            concurrent_heavy_workloads: 1,
        }
    }

    #[test]
    fn heavy_workload_is_queued_when_slots_are_full() {
        let decision = admit_workload(
            WorkloadKind::Inference,
            ResourceUse {
                memory_mib: 100,
                cpu_millicores: 100,
            },
            1,
            ResourceUse {
                memory_mib: 100,
                cpu_millicores: 100,
            },
            budget(),
        )
        .unwrap();
        assert_eq!(decision.decision, SchedulerDecision::Queue);
        assert!(decision.queued);
    }

    #[test]
    fn interactive_ui_is_not_queued() {
        let decision = admit_workload(
            WorkloadKind::InteractiveUi,
            ResourceUse {
                memory_mib: 20,
                cpu_millicores: 20,
            },
            1,
            ResourceUse {
                memory_mib: 900,
                cpu_millicores: 1800,
            },
            budget(),
        )
        .unwrap();
        assert_eq!(decision.decision, SchedulerDecision::Admit);
    }

    #[test]
    fn impossible_single_workload_is_typed_error() {
        let err = admit_workload(
            WorkloadKind::ProjectBuild,
            ResourceUse {
                memory_mib: 2048,
                cpu_millicores: 100,
            },
            0,
            ResourceUse {
                memory_mib: 0,
                cpu_millicores: 0,
            },
            budget(),
        )
        .unwrap_err();
        assert_eq!(err.code, CoreErrorCode::ResourceExhausted);
    }
}

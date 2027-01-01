use std::fmt::{Display, Formatter};

use crate::operation_registry::{registry_lock, OperationState, MAX_ACTIVE_OPERATIONS};
use pocketforge_domain::{
    admit_workload as domain_admit_workload, validate_project_spec as domain_validate_project_spec,
    CoreError as DomainError, CoreErrorCode as DomainErrorCode, ProjectSpec,
    ResourceBudget as DomainResourceBudget, ResourceUse as DomainResourceUse,
    WorkloadKind as DomainWorkloadKind, CORE_VERSION,
};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum BridgeErrorCode {
    InvalidInput,
    UnsupportedSchemaVersion,
    ResourceExhausted,
    Cancelled,
    DeadlineExceeded,
    Conflict,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct BridgeError {
    pub code: BridgeErrorCode,
    pub message: String,
    pub retryable: bool,
}

impl BridgeError {
    fn cancelled(operation_id: &str) -> Self {
        Self {
            code: BridgeErrorCode::Cancelled,
            message: format!("operation {operation_id} was cancelled"),
            retryable: false,
        }
    }
}

impl From<DomainError> for BridgeError {
    fn from(value: DomainError) -> Self {
        let code = match value.code {
            DomainErrorCode::InvalidInput => BridgeErrorCode::InvalidInput,
            DomainErrorCode::UnsupportedSchemaVersion => BridgeErrorCode::UnsupportedSchemaVersion,
            DomainErrorCode::ResourceExhausted => BridgeErrorCode::ResourceExhausted,
            DomainErrorCode::Cancelled => BridgeErrorCode::Cancelled,
            DomainErrorCode::Conflict => BridgeErrorCode::Conflict,
        };
        Self {
            code,
            message: value.message,
            retryable: value.retryable,
        }
    }
}

impl Display for BridgeError {
    fn fmt(&self, f: &mut Formatter<'_>) -> std::fmt::Result {
        write!(f, "{:?}: {}", self.code, self.message)
    }
}

impl std::error::Error for BridgeError {}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ProjectSpecRequest {
    pub schema_version: u32,
    pub project_id: String,
    pub display_name: String,
    pub template_id: String,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ValidationDiagnosticDto {
    pub field: String,
    pub message: String,
    pub fatal: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ProjectValidationResponse {
    pub accepted: bool,
    pub normalized_project_id: String,
    pub diagnostics: Vec<ValidationDiagnosticDto>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OperationProbeResult {
    pub operation_id: String,
    pub completed_steps: u32,
    pub cancelled: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum OperationLifecycleStateDto {
    Missing,
    Running,
    CancelRequested,
    Completed,
    Cancelled,
    TimedOut,
    CancelledBeforeStart,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OperationLifecycleSnapshot {
    pub operation_id: String,
    pub state: OperationLifecycleStateDto,
    pub completed_steps: u32,
    pub retained: bool,
}

fn lifecycle_state_dto(state: OperationState) -> OperationLifecycleStateDto {
    match state {
        OperationState::Running {
            cancel_requested: false,
        } => OperationLifecycleStateDto::Running,
        OperationState::Running {
            cancel_requested: true,
        } => OperationLifecycleStateDto::CancelRequested,
        OperationState::Completed => OperationLifecycleStateDto::Completed,
        OperationState::Cancelled => OperationLifecycleStateDto::Cancelled,
        OperationState::TimedOut => OperationLifecycleStateDto::TimedOut,
        OperationState::CancelledBeforeStart => OperationLifecycleStateDto::CancelledBeforeStart,
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum WorkloadKindDto {
    Inference,
    ProjectBuild,
    Indexing,
    Backup,
    Restore,
    InteractiveUi,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ResourceBudgetDto {
    pub memory_mib: u32,
    pub cpu_millicores: u32,
    pub concurrent_heavy_workloads: u8,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ResourceUseDto {
    pub memory_mib: u32,
    pub cpu_millicores: u32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SchedulerDecisionDto {
    Admit,
    Queue,
    Reject,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AdmissionDecisionDto {
    pub decision: SchedulerDecisionDto,
    pub reason: String,
    pub queued: bool,
}

const MAX_OPERATION_DURATION_MS: u32 = 30_000;
const MAX_OPERATION_ID_BYTES: usize = 128;
const PROBE_STEP_MS: u32 = 10;

fn validate_operation_id(operation_id: &str) -> Result<(), BridgeError> {
    if operation_id.is_empty() || operation_id.len() > MAX_OPERATION_ID_BYTES {
        return Err(BridgeError {
            code: BridgeErrorCode::InvalidInput,
            message: format!("operation id must contain 1..={MAX_OPERATION_ID_BYTES} bytes"),
            retryable: false,
        });
    }
    Ok(())
}

fn validate_probe_arguments(
    operation_id: &str,
    duration_ms: u32,
    timeout_ms: u32,
) -> Result<(), BridgeError> {
    validate_operation_id(operation_id)?;
    if duration_ms == 0
        || timeout_ms == 0
        || duration_ms > MAX_OPERATION_DURATION_MS
        || timeout_ms > MAX_OPERATION_DURATION_MS
    {
        return Err(BridgeError {
            code: BridgeErrorCode::InvalidInput,
            message: format!("duration and timeout must be in 1..={MAX_OPERATION_DURATION_MS} ms"),
            retryable: false,
        });
    }
    Ok(())
}

#[flutter_rust_bridge::frb(sync)]
pub fn core_version() -> String {
    CORE_VERSION.to_string()
}

#[flutter_rust_bridge::frb(sync)]
pub fn validate_project_spec(
    request: ProjectSpecRequest,
) -> Result<ProjectValidationResponse, BridgeError> {
    let result = domain_validate_project_spec(&ProjectSpec {
        schema_version: request.schema_version,
        project_id: request.project_id,
        display_name: request.display_name,
        template_id: request.template_id,
    })
    .map_err(BridgeError::from)?;

    Ok(ProjectValidationResponse {
        accepted: result.accepted,
        normalized_project_id: result.normalized_project_id,
        diagnostics: result
            .diagnostics
            .into_iter()
            .map(|d| ValidationDiagnosticDto {
                field: d.field,
                message: d.message,
                fatal: d.fatal,
            })
            .collect(),
    })
}

#[flutter_rust_bridge::frb(sync)]
pub fn admit_workload(
    kind: WorkloadKindDto,
    requested: ResourceUseDto,
    active_heavy: u8,
    active_use: ResourceUseDto,
    budget: ResourceBudgetDto,
) -> Result<AdmissionDecisionDto, BridgeError> {
    let domain_kind = match kind {
        WorkloadKindDto::Inference => DomainWorkloadKind::Inference,
        WorkloadKindDto::ProjectBuild => DomainWorkloadKind::ProjectBuild,
        WorkloadKindDto::Indexing => DomainWorkloadKind::Indexing,
        WorkloadKindDto::Backup => DomainWorkloadKind::Backup,
        WorkloadKindDto::Restore => DomainWorkloadKind::Restore,
        WorkloadKindDto::InteractiveUi => DomainWorkloadKind::InteractiveUi,
    };
    let result = domain_admit_workload(
        domain_kind,
        DomainResourceUse {
            memory_mib: requested.memory_mib,
            cpu_millicores: requested.cpu_millicores,
        },
        active_heavy,
        DomainResourceUse {
            memory_mib: active_use.memory_mib,
            cpu_millicores: active_use.cpu_millicores,
        },
        DomainResourceBudget {
            memory_mib: budget.memory_mib,
            cpu_millicores: budget.cpu_millicores,
            concurrent_heavy_workloads: budget.concurrent_heavy_workloads,
        },
    )
    .map_err(BridgeError::from)?;

    Ok(AdmissionDecisionDto {
        decision: match result.decision {
            pocketforge_domain::SchedulerDecision::Admit => SchedulerDecisionDto::Admit,
            pocketforge_domain::SchedulerDecision::Queue => SchedulerDecisionDto::Queue,
            pocketforge_domain::SchedulerDecision::Reject => SchedulerDecisionDto::Reject,
        },
        reason: result.reason,
        queued: result.queued,
    })
}

/// Starts a uniquely identified operation lifecycle. Pre-start cancellation is honored;
/// duplicate active or retained identifiers are conflicts rather than silent reuse.
#[flutter_rust_bridge::frb(sync)]
pub fn begin_operation(operation_id: String) -> Result<OperationLifecycleSnapshot, BridgeError> {
    validate_operation_id(&operation_id)?;
    let mut registry = registry_lock();
    if let Some(existing) = registry.records.get(&operation_id) {
        return match existing.state {
            OperationState::CancelledBeforeStart => Err(BridgeError::cancelled(&operation_id)),
            _ => Err(BridgeError {
                code: BridgeErrorCode::Conflict,
                message: format!("operation id {operation_id} is already retained or active"),
                retryable: false,
            }),
        };
    }
    let active = registry
        .records
        .values()
        .filter(|record| !record.state.terminal())
        .count();
    if active >= MAX_ACTIVE_OPERATIONS {
        return Err(BridgeError {
            code: BridgeErrorCode::ResourceExhausted,
            message: format!("at most {MAX_ACTIVE_OPERATIONS} concurrent operations are admitted"),
            retryable: true,
        });
    }
    registry.insert(
        operation_id.clone(),
        OperationState::Running {
            cancel_requested: false,
        },
    );
    Ok(OperationLifecycleSnapshot {
        operation_id,
        state: OperationLifecycleStateDto::Running,
        completed_steps: 0,
        retained: false,
    })
}

#[flutter_rust_bridge::frb(sync)]
pub fn cancel_operation(operation_id: String) -> Result<bool, BridgeError> {
    validate_operation_id(&operation_id)?;
    let mut registry = registry_lock();
    match registry.records.get_mut(&operation_id) {
        None => {
            registry.insert(operation_id, OperationState::CancelledBeforeStart);
            Ok(true)
        }
        Some(record) => match record.state {
            OperationState::Running { .. } => {
                record.state = if record.execution_started {
                    OperationState::Running {
                        cancel_requested: true,
                    }
                } else {
                    OperationState::Cancelled
                };
                registry.prune_terminal();
                Ok(true)
            }
            OperationState::Cancelled | OperationState::CancelledBeforeStart => Ok(true),
            OperationState::Completed | OperationState::TimedOut => Ok(false),
        },
    }
}

#[flutter_rust_bridge::frb(sync)]
pub fn operation_lifecycle_status(
    operation_id: String,
) -> Result<OperationLifecycleSnapshot, BridgeError> {
    validate_operation_id(&operation_id)?;
    let registry = registry_lock();
    Ok(match registry.records.get(&operation_id) {
        Some(record) => OperationLifecycleSnapshot {
            operation_id,
            state: lifecycle_state_dto(record.state),
            completed_steps: record.completed_steps,
            retained: record.state.terminal(),
        },
        None => OperationLifecycleSnapshot {
            operation_id,
            state: OperationLifecycleStateDto::Missing,
            completed_steps: 0,
            retained: false,
        },
    })
}

/// Removes terminal operation records while leaving active operations untouched.
#[flutter_rust_bridge::frb(sync)]
pub fn cleanup_finished_operations() -> u32 {
    let mut registry = registry_lock();
    let before = registry.records.len();
    registry
        .records
        .retain(|_, record| !record.state.terminal());
    (before - registry.records.len()) as u32
}

/// Bounded asynchronous proof of cooperative cancellation and timeout propagation.
///
/// This is deliberately a probe, not production work scheduling. Every operation id is
/// unique while retained, pre-start cancellation is honored, duplicate starts conflict,
/// and completion/cancellation transitions are serialized under one registry lock.
pub async fn cooperative_probe(
    operation_id: String,
    duration_ms: u32,
    timeout_ms: u32,
) -> Result<OperationProbeResult, BridgeError> {
    validate_probe_arguments(&operation_id, duration_ms, timeout_ms)?;

    {
        let mut registry = registry_lock();
        let Some(record) = registry.records.get_mut(&operation_id) else {
            return Err(BridgeError {
                code: BridgeErrorCode::InvalidInput,
                message: format!("operation {operation_id} must be begun before execution"),
                retryable: false,
            });
        };
        match record.state {
            OperationState::Running {
                cancel_requested: false,
            } => {
                record.execution_started = true;
            }
            OperationState::Running {
                cancel_requested: true,
            } => {
                record.state = OperationState::Cancelled;
                registry.prune_terminal();
                return Err(BridgeError::cancelled(&operation_id));
            }
            OperationState::CancelledBeforeStart | OperationState::Cancelled => {
                return Err(BridgeError::cancelled(&operation_id));
            }
            OperationState::Completed | OperationState::TimedOut => {
                return Err(BridgeError {
                    code: BridgeErrorCode::Conflict,
                    message: format!(
                        "operation id {operation_id} has already reached a terminal state"
                    ),
                    retryable: false,
                });
            }
        }
    }

    let steps = duration_ms.div_ceil(PROBE_STEP_MS).max(1);
    for step in 1..=steps {
        futures_timer::Delay::new(std::time::Duration::from_millis(PROBE_STEP_MS as u64)).await;
        let elapsed_ms = step.saturating_mul(PROBE_STEP_MS);
        let mut registry = registry_lock();
        let Some(record) = registry.records.get_mut(&operation_id) else {
            return Err(BridgeError {
                code: BridgeErrorCode::Conflict,
                message: format!("operation {operation_id} was removed while active"),
                retryable: false,
            });
        };
        if matches!(
            record.state,
            OperationState::Running {
                cancel_requested: true
            }
        ) {
            record.state = OperationState::Cancelled;
            registry.prune_terminal();
            return Err(BridgeError::cancelled(&operation_id));
        }
        if elapsed_ms > timeout_ms {
            record.state = OperationState::TimedOut;
            registry.prune_terminal();
            return Err(BridgeError {
                code: BridgeErrorCode::DeadlineExceeded,
                message: format!("operation {operation_id} exceeded its {timeout_ms} ms timeout"),
                retryable: false,
            });
        }
        record.completed_steps = step;
    }

    let mut registry = registry_lock();
    let Some(record) = registry.records.get_mut(&operation_id) else {
        return Err(BridgeError {
            code: BridgeErrorCode::Conflict,
            message: format!("operation {operation_id} was removed before completion"),
            retryable: false,
        });
    };
    if matches!(
        record.state,
        OperationState::Running {
            cancel_requested: true
        }
    ) {
        record.state = OperationState::Cancelled;
        registry.prune_terminal();
        return Err(BridgeError::cancelled(&operation_id));
    }
    record.state = OperationState::Completed;
    record.completed_steps = steps;
    registry.prune_terminal();

    Ok(OperationProbeResult {
        operation_id,
        completed_steps: steps,
        cancelled: false,
    })
}

#[flutter_rust_bridge::frb(init)]
pub fn init_app() {
    flutter_rust_bridge::setup_default_user_utils();
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn lifecycle_registry_handles_pre_cancellation_repeat_cleanup_and_poisoning() {
        let id = "rust-unit-pre-cancel".to_string();
        cleanup_finished_operations();
        assert!(cancel_operation(id.clone()).expect("pre-cancellation"));
        let status = operation_lifecycle_status(id.clone()).expect("status");
        assert_eq!(
            status.state,
            OperationLifecycleStateDto::CancelledBeforeStart
        );
        assert!(cancel_operation(id.clone()).expect("repeated cancellation is idempotent"));
        assert!(cleanup_finished_operations() >= 1);
        let missing = operation_lifecycle_status(id).expect("missing status");
        assert_eq!(missing.state, OperationLifecycleStateDto::Missing);

        let invalid = cancel_operation(String::new()).expect_err("empty ids are malformed");
        assert_eq!(invalid.code, BridgeErrorCode::InvalidInput);

        let poisoned = std::panic::catch_unwind(|| {
            let _guard = registry_lock();
            panic!("controlled test panic while holding the registry lock");
        });
        assert!(poisoned.is_err());
        assert!(cancel_operation("rust-unit-after-poison".to_string())
            .expect("registry recovers from poisoning"));
        cleanup_finished_operations();
        // Continue in the same test body: Rust unit tests execute in parallel by default and
        // this registry is intentionally process-global, so a separate test could race cleanup.
        for index in 0..80 {
            assert!(cancel_operation(format!("retention-probe-{index}")).expect("cancel"));
        }
        let retained = (0..80)
            .filter(|index| {
                operation_lifecycle_status(format!("retention-probe-{index}"))
                    .expect("status")
                    .state
                    != OperationLifecycleStateDto::Missing
            })
            .count();
        assert!(
            retained <= 64,
            "terminal retention must remain bounded, got {retained}"
        );
        cleanup_finished_operations();
    }
}

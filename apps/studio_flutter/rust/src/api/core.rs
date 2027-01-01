use std::collections::HashSet;
use std::fmt::{Display, Formatter};
use std::sync::{Mutex, OnceLock};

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

fn cancellation_registry() -> &'static Mutex<HashSet<String>> {
    static REGISTRY: OnceLock<Mutex<HashSet<String>>> = OnceLock::new();
    REGISTRY.get_or_init(|| Mutex::new(HashSet::new()))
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

#[flutter_rust_bridge::frb(sync)]
pub fn cancel_operation(operation_id: String) -> bool {
    cancellation_registry()
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
        .insert(operation_id)
}

pub async fn cooperative_probe(
    operation_id: String,
    duration_ms: u32,
) -> Result<OperationProbeResult, BridgeError> {
    cancellation_registry()
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
        .remove(&operation_id);

    let steps = duration_ms.div_ceil(10).max(1);
    for _step in 1..=steps {
        std::thread::sleep(std::time::Duration::from_millis(10));
        let cancelled = cancellation_registry()
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
            .contains(&operation_id);
        if cancelled {
            cancellation_registry()
                .lock()
                .unwrap_or_else(|poisoned| poisoned.into_inner())
                .remove(&operation_id);
            return Err(BridgeError::cancelled(&operation_id));
        }
    }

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

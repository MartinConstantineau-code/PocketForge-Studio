//! PocketForge authoritative domain core.
//!
//! Phase 4.2A deliberately exposes only stable contracts and validation logic.
//! Production persistence remains in the validated Kotlin/SQLCipher implementation.

pub mod contracts;
pub mod scheduler;

pub use contracts::{
    validate_project_spec, Capability, CoreError, CoreErrorCode, OperationKind, Platform,
    ProjectSpec, ValidationDiagnostic, ValidationResult, CORE_VERSION,
};
pub use scheduler::{
    admit_workload, AdmissionDecision, ResourceBudget, ResourceUse, SchedulerDecision, WorkloadKind,
};

use std::fmt::{Display, Formatter};

pub const CORE_VERSION: &str = "0.1.0";
pub const PROJECT_SCHEMA_VERSION: u32 = 1;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CoreErrorCode {
    InvalidInput,
    UnsupportedSchemaVersion,
    ResourceExhausted,
    Cancelled,
    Conflict,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CoreError {
    pub code: CoreErrorCode,
    pub message: String,
    pub retryable: bool,
}

impl CoreError {
    pub fn invalid_input(message: impl Into<String>) -> Self {
        Self {
            code: CoreErrorCode::InvalidInput,
            message: message.into(),
            retryable: false,
        }
    }

    pub fn unsupported_schema(version: u32) -> Self {
        Self {
            code: CoreErrorCode::UnsupportedSchemaVersion,
            message: format!(
                "project schema version {version} is newer than supported version {PROJECT_SCHEMA_VERSION}"
            ),
            retryable: false,
        }
    }
}

impl Display for CoreError {
    fn fmt(&self, f: &mut Formatter<'_>) -> std::fmt::Result {
        write!(f, "{:?}: {}", self.code, self.message)
    }
}

impl std::error::Error for CoreError {}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Platform {
    Android,
    Linux,
    Windows,
    Web,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Capability {
    RunStudio,
    DevelopApplications,
    CompileLocally,
    ExecuteGeneratedApplication,
    ExportProject,
    DeployToAndroid,
    DeployToDesktop,
    DeployToWeb,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum OperationKind {
    ValidateProject,
    ImportProject,
    ExportProject,
    AiInference,
    BuildGeneratedApplication,
    RestoreBackup,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ProjectSpec {
    pub schema_version: u32,
    pub project_id: String,
    pub display_name: String,
    pub template_id: String,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ValidationDiagnostic {
    pub field: String,
    pub message: String,
    pub fatal: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ValidationResult {
    pub accepted: bool,
    pub normalized_project_id: String,
    pub diagnostics: Vec<ValidationDiagnostic>,
}

pub fn validate_project_spec(spec: &ProjectSpec) -> Result<ValidationResult, CoreError> {
    if spec.schema_version > PROJECT_SCHEMA_VERSION {
        return Err(CoreError::unsupported_schema(spec.schema_version));
    }

    let mut diagnostics = Vec::new();
    let normalized = spec.project_id.trim().to_ascii_lowercase();

    if normalized.is_empty() {
        diagnostics.push(ValidationDiagnostic {
            field: "project_id".to_string(),
            message: "Project id is required.".to_string(),
            fatal: true,
        });
    } else if normalized.len() > 64 {
        diagnostics.push(ValidationDiagnostic {
            field: "project_id".to_string(),
            message: "Project id must be at most 64 characters.".to_string(),
            fatal: true,
        });
    } else if !normalized
        .chars()
        .all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || c == '-' || c == '_')
    {
        diagnostics.push(ValidationDiagnostic {
            field: "project_id".to_string(),
            message: "Project id may contain only lowercase letters, digits, '-' and '_'."
                .to_string(),
            fatal: true,
        });
    }

    if spec.display_name.trim().is_empty() {
        diagnostics.push(ValidationDiagnostic {
            field: "display_name".to_string(),
            message: "Display name is required.".to_string(),
            fatal: true,
        });
    } else if spec.display_name.chars().count() > 80 {
        diagnostics.push(ValidationDiagnostic {
            field: "display_name".to_string(),
            message: "Display name must be at most 80 characters.".to_string(),
            fatal: true,
        });
    }

    if spec.template_id.trim().is_empty() {
        diagnostics.push(ValidationDiagnostic {
            field: "template_id".to_string(),
            message: "Template id is required.".to_string(),
            fatal: true,
        });
    }

    let accepted = diagnostics.iter().all(|d| !d.fatal);
    Ok(ValidationResult {
        accepted,
        normalized_project_id: normalized,
        diagnostics,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn valid_spec() -> ProjectSpec {
        ProjectSpec {
            schema_version: 1,
            project_id: "Demo-App".into(),
            display_name: "Demo".into(),
            template_id: "blank".into(),
        }
    }

    #[test]
    fn valid_project_is_normalized() {
        let result = validate_project_spec(&valid_spec()).unwrap();
        assert!(result.accepted);
        assert_eq!(result.normalized_project_id, "demo-app");
    }

    #[test]
    fn future_schema_is_typed_error() {
        let mut spec = valid_spec();
        spec.schema_version = PROJECT_SCHEMA_VERSION + 1;
        let err = validate_project_spec(&spec).unwrap_err();
        assert_eq!(err.code, CoreErrorCode::UnsupportedSchemaVersion);
        assert!(!err.retryable);
    }

    #[test]
    fn invalid_fields_are_reported_without_panicking() {
        let spec = ProjectSpec {
            schema_version: 1,
            project_id: "bad id!".into(),
            display_name: "".into(),
            template_id: "".into(),
        };
        let result = validate_project_spec(&spec).unwrap();
        assert!(!result.accepted);
        assert_eq!(result.diagnostics.len(), 3);
    }
}

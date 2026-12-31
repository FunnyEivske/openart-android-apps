//! Android Storage Access Framework (SAF) request/response types and workspace path helpers.

/// Whether the user asked Android's document picker to open or create a file.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SafAction {
    OpenDocument,
    CreateDocument,
}

/// Request sent from Rust UI adapter to `OpenArtActivity.kt` (`ACTION_OPEN_DOCUMENT` / `ACTION_CREATE_DOCUMENT`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SafFileRequest {
    pub request_id: u64,
    pub action: SafAction,
    pub suggested_name: Option<String>,
    pub mime_types: Vec<String>,
    pub extensions: Vec<String>,
}

impl SafFileRequest {
    pub fn open(request_id: u64, extensions: &[&str]) -> Self {
        Self {
            request_id,
            action: SafAction::OpenDocument,
            suggested_name: None,
            mime_types: vec!["*/*".to_string()],
            extensions: extensions.iter().map(|e| e.to_string()).collect(),
        }
    }

    pub fn save(request_id: u64, suggested_name: &str, mime_type: &str) -> Self {
        Self {
            request_id,
            action: SafAction::CreateDocument,
            suggested_name: Some(suggested_name.to_string()),
            mime_types: vec![mime_type.to_string()],
            extensions: Vec::new(),
        }
    }
}

/// Response returned from Kotlin after reading/creating the document URI.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SafFileResult {
    pub request_id: u64,
    pub content_uri: String,
    pub display_name: String,
    pub bytes: Option<Vec<u8>>,
    pub cancelled: bool,
}

/// Standard shared workspace folder layout inside Android `Documents/OpenArt/<AppName>`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct WorkspacePaths {
    pub app_folder_name: String,
    pub root_relative_path: String,
}

impl WorkspacePaths {
    pub fn for_app(app_name: &str) -> Self {
        let clean: String = app_name
            .chars()
            .filter(|c| c.is_alphanumeric() || *c == '_' || *c == '-' || *c == ' ')
            .collect::<String>()
            .trim()
            .replace(' ', "_");
        let root_relative_path = format!("Documents/OpenArt/{}", clean);
        Self {
            app_folder_name: clean,
            root_relative_path,
        }
    }
}

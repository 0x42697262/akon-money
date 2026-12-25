//! Why a sync flow stopped, inside the facade: a server answer the flow may still handle (a moved
//! head, a compacted cursor), a store or sync rule, or a code the user sees. Every one leaves the
//! facade as an `FfiError` with its `ErrorCode`.

use store::error::{ErrorCode, StoreError};
use sync::error::SyncError;
use sync::transport::TransportError;
use sync::wire::WireError;

use crate::error::FfiError;
use crate::sync::http::{transport_code, wire_code};

#[derive(Debug)]
pub(crate) enum Fail {
    Wire(WireError),
    Store(StoreError),
    Code(ErrorCode),
}

impl From<WireError> for Fail {
    fn from(error: WireError) -> Self {
        Self::Wire(error)
    }
}

impl From<StoreError> for Fail {
    fn from(error: StoreError) -> Self {
        Self::Store(error)
    }
}

impl From<SyncError> for Fail {
    fn from(error: SyncError) -> Self {
        Self::Store(StoreError::Sync(error))
    }
}

impl From<TransportError> for Fail {
    fn from(error: TransportError) -> Self {
        match error {
            TransportError::Server(wire) => Self::Wire(wire),
            other => Self::Code(transport_code(&other)),
        }
    }
}

impl From<FfiError> for Fail {
    fn from(error: FfiError) -> Self {
        match error {
            FfiError::Validation { code, .. } | FfiError::NotFound { code, .. } | FfiError::Storage { code, .. } => {
                Self::Code(code)
            }
        }
    }
}

impl Fail {
    pub(crate) fn code(&self) -> ErrorCode {
        match self {
            Self::Wire(wire) => wire_code(wire),
            Self::Store(store) => store.code(),
            Self::Code(code) => code.clone(),
        }
    }
}

impl From<Fail> for FfiError {
    fn from(fail: Fail) -> Self {
        match fail {
            Fail::Store(error) => FfiError::from(error),
            other => FfiError::storage(other.code()),
        }
    }
}

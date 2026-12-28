//! The single-file host in process: an account gets tables only from a successful
//! `register/finish` and loses them as soon as its row is gone (here: a refused creation), and
//! housekeeping walks every account (ADR 0031).
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing, clippy::panic)]

mod common;
#[path = "../../../crates/sync-server/tests/support/mod.rs"]
mod support;

use akon_sync::database::{account_ids, open};
use akon_sync::host::SelfHost;
use rand_core::OsRng;
use support::{cheap_registration, device_info, random_uuid, test_wraps, Server, PASSPHRASE};
use sync::keys::WrapVersion;
use sync::opaque::ServerKey;
use sync::transport::{self, HttpRequest, HttpResponse};
use sync::wire::{Bytes, RegisterFinishRequest, RegisterStartRequest, WireError};
use sync_server::constants::{Limits, MS_PER_DAY};
use sync_server::gateway::{self, Context};
use sync_server::invite::RegistrationMode;
use sync_server::local::block_on;
use sync_server::opaque::OpaqueSetup;

const NOW: u64 = 1_800_000_000_000;

fn send(host: &SelfHost<'_>, request: &HttpRequest) -> HttpResponse {
    let context = Context { request_id: "test".into(), client_ip: Some("203.0.113.1".into()) };
    block_on(gateway::route(host, request, &context)).0
}

fn sign_up(host: &SelfHost<'_>, holder: &Server, name: &str, wrap_size: Option<usize>) -> Result<(), WireError> {
    let upload = cheap_registration(holder, name, PASSPHRASE, |request| {
        let body = RegisterStartRequest { account_name: name.into(), registration_request: Bytes(request) };
        transport::parse_json(&send(host, &transport::register_start(&body).unwrap())).map_err(|_| WireError::NotFound)
    })?;
    let account_id = random_uuid();
    let (wrap_p, wrap_r) = test_wraps(account_id, 1, WrapVersion { version: 1, generation: 1 }, 1);
    let body = RegisterFinishRequest {
        account_id,
        account_name: name.into(),
        registration_upload: Bytes(upload),
        wrap_p: Bytes(wrap_size.map_or(wrap_p, |size| vec![0; size])),
        wrap_r: Bytes(wrap_r),
        recovery_auth_hash: Bytes(vec![0x11; 32]),
        ksf_version: 1,
        device: device_info(random_uuid()),
    };
    match transport::parse_empty(&send(host, &transport::register_finish(&body).unwrap())) {
        Err(transport::TransportError::Server(error)) => Err(error),
        _ => Ok(()),
    }
}

#[test]
fn an_account_has_tables_only_while_its_row_exists_and_housekeeping_walks_every_account() {
    let dir = common::data_dir("host");
    std::fs::create_dir_all(&dir).unwrap();
    let connection = open(&dir.join("sync.db")).unwrap();
    let setup = OpaqueSetup::generate(&mut OsRng);
    let holder = Server::remote("unused:0", ServerKey(setup.public_key()));
    let host = SelfHost {
        connection: &connection,
        setup: &setup,
        limits: Limits::default(),
        registration: RegistrationMode::FirstAccount,
        now: NOW,
    };
    let refused = sign_up(&host, &holder, "juan", Some(4_096)).unwrap_err();
    assert!(matches!(refused, WireError::Malformed { .. }), "{refused:?}");
    assert!(account_ids(&connection).unwrap().is_empty(), "a refused creation leaves no tables");
    sign_up(&host, &holder, "maria", None).unwrap();
    assert_eq!(account_ids(&connection).unwrap().len(), 1);
    let later = SelfHost { now: NOW + MS_PER_DAY, ..host };
    assert_eq!(later.housekeep().unwrap(), 1);
    assert_eq!(account_ids(&connection).unwrap().len(), 1, "a live account keeps its tables");
}

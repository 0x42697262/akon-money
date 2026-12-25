//! §19.3 and phase 4 gate A: what requests that are not yet authenticated may touch (M1), the
//! per-IP buckets of IPv6 clients (L1), a name claim in flight (L2) and the deleted-account oracle
//! of `/passphrase/start` during a recovery (L3), against both storages.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

mod support;

use support::{
    backends, call, call_empty, cheap_login, cheap_login_start, cheap_reauth, cheap_registration, cheap_sign_up,
    device_info, random_uuid, test_wraps, Server, LAPTOP_IP, PASSPHRASE, PHONE_IP, TABLET_IP,
};
use sync::keys::WrapVersion;
use sync::transport::{self, Auth};
use sync::wire::{
    AppendRequest, Bytes, LoginFinishRequest, LoginIntent, PassphraseStartRequest, ReauthStartRequest,
    RecoveryFinishRequest, RecoveryIntent, RecoveryStartRequest, RegisterFinishRequest, RegisterFinishResponse,
    RegisterStartRequest, RegistrationStartResponse, WireError,
};
use sync_server::account::{AccountCall, Answer};
use sync_server::constants::{DELETED_ACCOUNT_NOTICE_DAYS, MS_PER_DAY, REAUTH_TTL_MS, REGISTER_RATE, ROLE_SHARDS};
use sync_server::directory::{name_object, DirectoryCall};
use sync_server::gateway::Host;
use sync_server::local::block_on;

const WRONG: &str = "not the passphrase at all, sorry";
const FLOOD: usize = 40;

fn each(test: impl Fn(&Server)) {
    for backend in backends() {
        test(&Server::new(backend));
    }
}

/// Also on the Worker under `wrangler dev` when `AKON_SYNC_WORKER` is set (clock-free cases only).
fn everywhere(test: impl Fn(&Server)) {
    for server in support::servers_everywhere() {
        test(&server);
    }
}

fn flood_ip(index: usize) -> String {
    format!("10.20.{}.{}", index / 200, index % 200)
}

fn made_up_token() -> Vec<u8> {
    random_uuid().as_bytes().repeat(2)
}

fn register_start(server: &Server, name: &str, ip: &str) -> Result<RegistrationStartResponse, WireError> {
    let (_, request) =
        sync::opaque::registration_start_with::<opaque_ke::ksf::Identity, _>(&mut rand_core::OsRng, b"x").unwrap();
    let body = RegisterStartRequest { account_name: name.into(), registration_request: Bytes(request) };
    call(server, &transport::register_start(&body).unwrap(), ip)
}

/// A `register/finish` whose `wrap_p` is malformed: the name is claimed, then the account refused.
fn broken_register_finish(server: &Server, name: &str, ip: &str) -> Result<RegisterFinishResponse, WireError> {
    let upload = cheap_registration(server, name, PASSPHRASE, |request| {
        let body = RegisterStartRequest { account_name: name.into(), registration_request: Bytes(request) };
        call(server, &transport::register_start(&body).unwrap(), ip)
    })?;
    let account_id = random_uuid();
    let (_, wrap_r) = test_wraps(account_id, 1, WrapVersion { version: 1, generation: 1 }, 1);
    let body = RegisterFinishRequest {
        account_id,
        account_name: name.into(),
        registration_upload: Bytes(upload),
        wrap_p: Bytes(vec![0; 8]),
        wrap_r: Bytes(wrap_r),
        recovery_auth_hash: Bytes(vec![0x11; 32]),
        ksf_version: 1,
        device: device_info(random_uuid()),
    };
    call(server, &transport::register_finish(&body).unwrap(), ip)
}

#[test]
fn requests_with_made_up_tokens_reach_no_account_at_all() {
    each(|server| {
        cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let (objects, calls) = (server.host.account_objects(), server.host.account_calls());
        for index in 0..FLOOD {
            let (account_id, token) = (random_uuid(), made_up_token());
            let ip = flood_ip(index);
            let device = Auth::Device { account_id, device_token: &token };
            assert_eq!(
                support::call::<serde_json::Value>(server, &transport::head(device), &ip).err(),
                Some(WireError::Unauthenticated)
            );
            let append = AppendRequest { base_seq: 0, envelopes: Vec::new() };
            let pushed = call::<serde_json::Value>(server, &transport::append(device, &append).unwrap(), &ip);
            assert_eq!(pushed.err(), Some(WireError::Unauthenticated));
            let reauth = ReauthStartRequest { credential_request: Bytes(vec![0; 32]) };
            let started = call::<serde_json::Value>(server, &transport::reauth_start(device, &reauth).unwrap(), &ip);
            assert_eq!(started.err(), Some(WireError::Unauthenticated));
            let recovery = Auth::Recovery { account_id, recovery_token: &token };
            let body =
                RecoveryFinishRequest { registration_upload: None, wrap_p: None, device: device_info(random_uuid()) };
            let finished =
                call::<serde_json::Value>(server, &transport::recovery_finish(recovery, &body).unwrap(), &ip);
            assert_eq!(finished.err(), Some(WireError::Unauthenticated));
            let start = PassphraseStartRequest { registration_request: Bytes(vec![0; 32]) };
            let request = transport::passphrase_start_for_recovery(account_id, &token, &start).unwrap();
            assert_eq!(call::<serde_json::Value>(server, &request, &ip).err(), Some(WireError::Unauthenticated));
        }
        assert_eq!(server.host.account_objects(), objects, "no account storage for a made-up account");
        assert_eq!(server.host.account_calls(), calls, "a made-up token is refused before any account is called");
    });
}

#[test]
fn unknown_names_create_no_account_and_touch_only_a_fixed_set_of_other_objects() {
    each(|server| {
        cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let calls = server.host.account_calls();
        for index in 0..FLOOD {
            let ip = flood_ip(index);
            let name = format!("nobody{index}");
            let (_, started) = cheap_login_start(server, &name, WRONG, LoginIntent::SignIn, None, &ip).unwrap();
            let body = LoginFinishRequest {
                login_id: started.login_id,
                credential_finalization: Bytes(vec![0; 64]),
                device: device_info(random_uuid()),
            };
            let finished = call::<serde_json::Value>(server, &transport::login_finish(&body).unwrap(), &ip);
            assert_eq!(finished.err(), Some(WireError::LoginFailed));
            let forged = LoginFinishRequest {
                login_id: Bytes([random_uuid().as_bytes().as_slice(), &made_up_token()].concat()),
                credential_finalization: Bytes(vec![0; 64]),
                device: device_info(random_uuid()),
            };
            let finished = call::<serde_json::Value>(server, &transport::login_finish(&forged).unwrap(), &ip);
            assert_eq!(finished.err(), Some(WireError::LoginFailed));
            let recovery = RecoveryStartRequest {
                account_name: name.clone(),
                recovery_auth: Bytes(vec![0x33; 32]),
                intent: RecoveryIntent::Recover,
                prior_device_token: Some(Bytes(made_up_token())),
            };
            let recovered = call::<serde_json::Value>(server, &transport::recovery_start(&recovery).unwrap(), &ip);
            assert_eq!(recovered.err(), Some(WireError::RecoveryFailed));
            register_start(server, &format!("newcomer{index}"), &ip).unwrap();
        }
        assert_eq!(server.host.account_objects(), 1, "only juan has storage");
        assert_eq!(server.host.account_calls(), calls, "unknown names are answered without an account");
        assert!(server.host.name_objects() <= ROLE_SHARDS, "{} name objects", server.host.name_objects());
        assert!(server.host.address_objects() <= ROLE_SHARDS, "{} address objects", server.host.address_objects());
    });
}

#[test]
fn an_account_has_storage_only_after_a_successful_registration_and_until_its_notice_ends() {
    each(|server| {
        assert_eq!(broken_register_finish(server, "juan", PHONE_IP).err(), Some(WireError::malformed("wrap_p")));
        assert_eq!(server.host.account_objects(), 0, "a refused registration leaves no account");
        let phone = cheap_sign_up(server, "maria", PHONE_IP).unwrap();
        assert_eq!(server.host.account_objects(), 1);
        let tablet = cheap_login(server, "maria", PASSPHRASE, LoginIntent::SignIn, None, TABLET_IP).unwrap().0;
        let reauth = cheap_reauth(server, &phone, PASSPHRASE).unwrap().reauth_token.0;
        call_empty(server, &transport::delete_account(phone.reauthed(&reauth)), PHONE_IP).unwrap();
        server.host.advance(DELETED_ACCOUNT_NOTICE_DAYS * MS_PER_DAY);
        assert_eq!(support::head(server, &tablet), Err(WireError::Unauthenticated), "the notice ends");
        assert_eq!(server.host.account_objects(), 0, "nothing is left of a deleted account");
    });
}

#[test]
fn ipv6_clients_share_the_buckets_of_their_64_prefix() {
    each(|server| {
        for host in 1..=REGISTER_RATE {
            register_start(server, &format!("person{host}"), &format!("2001:db8:1:2::{host}")).unwrap();
        }
        let limited = register_start(server, "one-more", "2001:db8:1:2:ffff:ffff:ffff:ffff");
        assert!(matches!(limited, Err(WireError::RateLimited { .. })), "the same /64: {:?}", limited.err());
        assert!(register_start(server, "one-more", "2001:db8:1:3::1").is_ok(), "another /64");
        assert!(register_start(server, "and-more", "203.0.113.77").is_ok());
    });
}

#[test]
fn a_name_claim_whose_account_is_not_there_yet_is_not_taken_over_before_reauth_ttl() {
    each(|server| {
        assert!(broken_register_finish(server, "juan", PHONE_IP).is_err());
        let early = cheap_sign_up(server, "juan", LAPTOP_IP);
        assert_eq!(early.err(), Some(WireError::AccountNameTaken), "a claim in flight is not replaced at once");
        server.host.advance(REAUTH_TTL_MS);
        assert!(cheap_sign_up(server, "juan", LAPTOP_IP).is_ok(), "a claim whose account never came is stale");
    });
}

#[test]
fn passphrase_start_with_a_made_up_recovery_token_answers_alike_for_deleted_and_live_accounts() {
    everywhere(|server| {
        let juan = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let maria = cheap_sign_up(server, "maria", TABLET_IP).unwrap();
        let reauth = cheap_reauth(server, &juan, PASSPHRASE).unwrap().reauth_token.0;
        call_empty(server, &transport::delete_account(juan.reauthed(&reauth)), PHONE_IP).unwrap();
        let start = PassphraseStartRequest { registration_request: Bytes(vec![0; 32]) };
        for account_id in [juan.account_id, maria.account_id, random_uuid()] {
            let request = transport::passphrase_start_for_recovery(account_id, &made_up_token(), &start).unwrap();
            let answer = call::<serde_json::Value>(server, &request, LAPTOP_IP);
            assert_eq!(answer.err(), Some(WireError::Unauthenticated), "{account_id}");
        }
        let issued = transport::passphrase_start_for_recovery(juan.account_id, &juan.token, &start).unwrap();
        let answer = call::<serde_json::Value>(server, &issued, LAPTOP_IP);
        assert_eq!(answer.err(), Some(WireError::Unauthenticated), "a token this server issued, of no recovery");
    });
}

#[test]
fn two_registrations_of_one_name_never_both_succeed() {
    each(|server| {
        let first = random_uuid();
        let claim = DirectoryCall::Claim {
            account_name: "juan".into(),
            account_id: first,
            replacing: None,
            holder_deleted: false,
        };
        let claimed = block_on(server.host.directory(&name_object("juan"), claim)).unwrap().unwrap();
        let sync_server::directory::DirectoryAnswer::Claimed { claimed_at } = claimed else {
            panic!("the first claim: {claimed:?}");
        };
        let upload = cheap_registration(server, "juan", PASSPHRASE, |request| {
            let body = RegisterStartRequest { account_name: "juan".into(), registration_request: Bytes(request) };
            call(server, &transport::register_start(&body).unwrap(), PHONE_IP)
        })
        .unwrap();
        server.host.advance(REAUTH_TTL_MS);
        cheap_sign_up(server, "juan", LAPTOP_IP).unwrap();
        let (wrap_p, wrap_r) = test_wraps(first, 1, WrapVersion { version: 1, generation: 1 }, 1);
        let request = RegisterFinishRequest {
            account_id: first,
            account_name: "juan".into(),
            registration_upload: Bytes(upload),
            wrap_p: Bytes(wrap_p),
            wrap_r: Bytes(wrap_r),
            recovery_auth_hash: Bytes(vec![0x11; 32]),
            ksf_version: 1,
            device: device_info(random_uuid()),
        };
        let late: Result<Answer, WireError> =
            block_on(server.host.account(first, AccountCall::Create { request, claimed_at })).unwrap();
        assert_eq!(
            late.err(),
            Some(WireError::AccountNameTaken),
            "the first registration's create came after its claim went"
        );
        assert_eq!(server.host.account_objects(), 1);
    });
}

/// The local host, with one action run just before the first claim that replaces another one: what
/// a slow first registration can do between a second registration's existence check and its claim.
struct Racing<'a> {
    server: &'a Server,
    before_replacing: std::cell::RefCell<Option<Box<dyn FnOnce() + 'a>>>,
}

impl Host for Racing<'_> {
    fn setup(&self) -> &sync_server::opaque::OpaqueSetup {
        self.server.host.setup()
    }

    fn now_ms(&self) -> u64 {
        self.server.host.now_ms()
    }

    fn limits(&self) -> sync_server::constants::Limits {
        self.server.host.limits
    }

    async fn account(
        &self,
        account_id: sync_server::Uuid,
        call: AccountCall,
    ) -> Result<Result<Answer, WireError>, WireError> {
        self.server.host.account(account_id, call).await
    }

    async fn directory(
        &self,
        object: &str,
        call: DirectoryCall,
    ) -> Result<Result<sync_server::directory::DirectoryAnswer, WireError>, WireError> {
        if matches!(call, DirectoryCall::Claim { replacing: Some(_), .. }) {
            if let Some(action) = self.before_replacing.borrow_mut().take() {
                action();
            }
        }
        self.server.host.directory(object, call).await
    }

    async fn limiter(
        &self,
        object: &str,
        address: &str,
        limit: sync_server::directory::Limit,
    ) -> Result<Result<(), WireError>, WireError> {
        self.server.host.limiter(object, address, limit).await
    }
}

fn finish_request(server: &Server, name: &str, account_id: sync_server::Uuid) -> RegisterFinishRequest {
    let upload = cheap_registration(server, name, PASSPHRASE, |request| {
        let body = RegisterStartRequest { account_name: name.into(), registration_request: Bytes(request) };
        call(server, &transport::register_start(&body).unwrap(), LAPTOP_IP)
    })
    .unwrap();
    let (wrap_p, wrap_r) = test_wraps(account_id, 1, WrapVersion { version: 1, generation: 1 }, 1);
    RegisterFinishRequest {
        account_id,
        account_name: name.into(),
        registration_upload: Bytes(upload),
        wrap_p: Bytes(wrap_p),
        wrap_r: Bytes(wrap_r),
        recovery_auth_hash: Bytes(vec![0x11; 32]),
        ksf_version: 1,
        device: device_info(random_uuid()),
    }
}

#[test]
fn a_registration_never_takes_a_name_whose_first_account_was_created_while_it_checked() {
    each(|server| {
        let first = random_uuid();
        let first_request = finish_request(server, "juan", first);
        let second_request = finish_request(server, "juan", random_uuid());
        let claim = DirectoryCall::Claim {
            account_name: "juan".into(),
            account_id: first,
            replacing: None,
            holder_deleted: false,
        };
        let claimed = block_on(server.host.directory(&name_object("juan"), claim)).unwrap().unwrap();
        let sync_server::directory::DirectoryAnswer::Claimed { claimed_at } = claimed else {
            panic!("{claimed:?}");
        };
        server.host.set_now(claimed_at + REAUTH_TTL_MS - 2);
        let created = std::cell::Cell::new(false);
        let racing = Racing {
            server,
            before_replacing: std::cell::RefCell::new(Some(Box::new(|| {
                server.host.set_now(claimed_at + REAUTH_TTL_MS - 1);
                let create = AccountCall::Create { request: first_request.clone(), claimed_at };
                created.set(block_on(server.host.account(first, create)).unwrap().is_ok());
                server.host.set_now(claimed_at + REAUTH_TTL_MS + 1);
            }))),
        };
        let context = sync_server::gateway::Context { request_id: "race".into(), client_ip: Some(PHONE_IP.into()) };
        let request = transport::register_finish(&second_request).unwrap();
        let (response, _) = block_on(sync_server::gateway::route(&racing, &request, &context));
        assert!(created.get(), "the first registration's create landed just inside its claim's age");
        assert_eq!(
            transport::parse_json::<RegisterFinishResponse>(&response).err(),
            Some(transport::TransportError::Server(WireError::AccountNameTaken)),
            "the second registration must not take the name of a live account"
        );
        let lookup = DirectoryCall::Lookup { account_name: "juan".into() };
        let holder = block_on(server.host.directory(&name_object("juan"), lookup)).unwrap().unwrap();
        assert_eq!(holder, sync_server::directory::DirectoryAnswer::Holder { account_id: Some(first) });
    });
}

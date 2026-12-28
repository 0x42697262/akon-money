//! `akon-sync`: the self-hosted sync server and its admin tools (ADR 0031, `README.md`).

use std::net::SocketAddr;
use std::process::ExitCode;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use akon_sync::admin;
use akon_sync::clock;
use akon_sync::config::{Cli, Command, ServeArgs};
use akon_sync::constants::HOUSEKEEPING_INTERVAL_S;
use akon_sync::database::{database_path, ensure_private_dir, fail, lock, open, run_as_owner, Failure};
use akon_sync::host::SelfHost;
use akon_sync::http::{router, Server};
use akon_sync::listen::{self, Connections};
use clap::Parser;
use tokio::sync::Semaphore;

/// The data directory a command works in, when it has one (a check of another file has none).
fn data_dir(command: &Command) -> Option<&std::path::Path> {
    match command {
        Command::Serve(args) => Some(&args.data.data_dir),
        Command::Setup(dir) | Command::PublicKey(dir) => Some(&dir.data_dir),
        Command::Invite(args) => Some(&args.data.data_dir),
        Command::Backup(args) => Some(&args.data.data_dir),
        Command::Restore(args) => Some(&args.data.data_dir),
        Command::Check(args) => args.file.is_none().then_some(args.data.data_dir.as_path()),
        Command::Account(args) => Some(&args.data.data_dir),
    }
}

fn main() -> ExitCode {
    let cli = Cli::parse();
    if let Some(Err(failure)) = data_dir(&cli.command).map(run_as_owner) {
        eprintln!("akon-sync: {failure}");
        return ExitCode::FAILURE;
    }
    let outcome = match cli.command {
        Command::Serve(args) => serve(&args).map(|()| String::new()),
        Command::Setup(dir) => admin::setup(&dir.data_dir).inspect(|_| {
            eprintln!("Wrote the OPAQUE server setup. Keep an offline copy of it: losing it locks every account out.");
            eprintln!("The app pins this public key (akon.syncServerKey):");
        }),
        Command::PublicKey(dir) => admin::public_key(&dir.data_dir),
        Command::Invite(args) => admin::invite(&args),
        Command::Backup(args) => admin::backup(&args),
        Command::Restore(args) => admin::restore(&args),
        Command::Check(args) => admin::check(&args),
        Command::Account(args) => admin::account(&args),
    };
    match outcome {
        Ok(text) => {
            if !text.is_empty() {
                println!("{text}");
            }
            ExitCode::SUCCESS
        }
        Err(failure) => {
            eprintln!("akon-sync: {failure}");
            ExitCode::FAILURE
        }
    }
}

fn serve(args: &ServeArgs) -> Result<(), Failure> {
    let data_dir = &args.data.data_dir;
    ensure_private_dir(data_dir)?;
    let _lock = lock(data_dir)?;
    let setup = admin::load_setup(data_dir)?;
    let connection = open(&database_path(data_dir))?;
    let server = Arc::new(Server {
        database: Mutex::new(connection),
        setup,
        limits: args.limits(),
        registration: args.registration,
        permits: Semaphore::new(args.max_concurrent_requests),
        timeout: Duration::from_secs(args.request_timeout_s),
    });
    let runtime = tokio::runtime::Builder::new_current_thread()
        .enable_io()
        .enable_time()
        .build()
        .map_err(|error| fail("cannot start the runtime", error))?;
    runtime.block_on(async {
        let listener = tokio::net::TcpListener::bind(SocketAddr::new(args.listen, args.port))
            .await
            .map_err(|error| fail(&format!("cannot listen on {}:{}", args.listen, args.port), error))?;
        let bound = listener.local_addr().map_err(|error| fail("cannot read the bound address", error))?;
        eprintln!("akon-sync: listening on {bound} (registration: {})", args.registration);
        tokio::spawn(housekeeping(Arc::clone(&server)));
        let connections = Connections {
            max: args.max_connections,
            header_timeout: Duration::from_secs(args.header_timeout_s),
            write_timeout: Duration::from_secs(args.write_timeout_s),
            lifetime: Duration::from_secs(args.connection_lifetime_s),
        };
        listen::serve(listener, router(server), connections, shutdown()).await;
        Ok(())
    })
}

async fn housekeeping(server: Arc<Server>) {
    let mut ticks = tokio::time::interval(Duration::from_secs(HOUSEKEEPING_INTERVAL_S));
    loop {
        ticks.tick().await;
        let shared = Arc::clone(&server);
        let swept = tokio::task::spawn_blocking(move || {
            let connection = shared.database.lock().ok()?;
            let host = SelfHost {
                connection: &connection,
                setup: &shared.setup,
                limits: shared.limits,
                registration: shared.registration,
                now: clock::now_ms(),
            };
            host.housekeep().ok()
        })
        .await;
        if !matches!(swept, Ok(Some(_))) {
            eprintln!("akon-sync: housekeeping failed; it runs again in {HOUSEKEEPING_INTERVAL_S} s");
        }
    }
}

async fn shutdown() {
    let interrupt = tokio::signal::ctrl_c();
    let mut terminate = tokio::signal::unix::signal(tokio::signal::unix::SignalKind::terminate()).ok();
    let terminated = async {
        match terminate.as_mut() {
            Some(signal) => {
                signal.recv().await;
            }
            None => std::future::pending::<()>().await,
        }
    };
    tokio::select! {
        _ = interrupt => {}
        () = terminated => {}
    }
}

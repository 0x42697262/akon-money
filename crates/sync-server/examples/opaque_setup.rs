//! The owner's tool for the server's OPAQUE secret (server/cloudflare/README.md):
//!
//! - `cargo run -q -p sync-server --example opaque_setup -- generate` prints a new `ServerSetup`
//!   (base64url) on stdout, for `wrangler secret put OPAQUE_SERVER_SETUP` and the offline copy, and
//!   its public key (hex) on stderr, for `PINNED_OPAQUE_SERVER_KEY`;
//! - `... -- public-key` reads a setup on stdin and prints its public key (hex), to check the pin
//!   against the offline copy.
//!
//! The secret is never written to a file by this tool.

use std::io::Read;

use rand_core::OsRng;
use sync::wire::Bytes;
use sync_server::opaque::OpaqueSetup;

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|byte| format!("{byte:02x}")).collect()
}

fn main() -> std::process::ExitCode {
    match std::env::args().nth(1).as_deref() {
        Some("generate") => {
            let setup = OpaqueSetup::generate(&mut OsRng);
            println!("{}", Bytes::encode(&setup.to_bytes()));
            eprintln!("public key: {}", hex(&setup.public_key()));
            std::process::ExitCode::SUCCESS
        }
        Some("public-key") => {
            let mut text = String::new();
            if std::io::stdin().read_to_string(&mut text).is_err() {
                return std::process::ExitCode::FAILURE;
            }
            match Bytes::decode(text.trim()).and_then(|bytes| OpaqueSetup::from_bytes(&bytes)) {
                Some(setup) => {
                    println!("{}", hex(&setup.public_key()));
                    std::process::ExitCode::SUCCESS
                }
                None => {
                    eprintln!("not a ServerSetup");
                    std::process::ExitCode::FAILURE
                }
            }
        }
        _ => {
            eprintln!("usage: opaque_setup generate | public-key < setup.txt");
            std::process::ExitCode::FAILURE
        }
    }
}

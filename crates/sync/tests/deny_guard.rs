//! The two `deny.toml` advisory ignores of O-18 are justified only for the exact dependency tree
//! they were reviewed against (gate A round 1, L6): `opaque-ke` 4.0.1 with the ristretto255
//! feature only (no NIST curve, no ECDSA, so `crypto-bigint` is never called), and
//! `curve25519-dalek` 4.1.3 built by a stable compiler (its AVX-512 backend needs nightly). This test
//! fails when any of that changes while the ignores remain, so they are re-justified or removed.
#![allow(clippy::unwrap_used, clippy::expect_used)]

use std::collections::BTreeMap;

const IGNORES: [&str; 2] = ["RUSTSEC-2026-0387", "RUSTSEC-2026-0620"];

fn root() -> std::path::PathBuf {
    std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../..")
}

fn locked_versions() -> BTreeMap<String, Vec<String>> {
    let lock = std::fs::read_to_string(root().join("Cargo.lock")).unwrap();
    let mut versions: BTreeMap<String, Vec<String>> = BTreeMap::new();
    let mut name = None;
    for line in lock.lines() {
        if let Some(found) = line.strip_prefix("name = \"") {
            name = Some(found.trim_end_matches('"').to_string());
        } else if let (Some(found), Some(current)) = (line.strip_prefix("version = \""), name.take()) {
            versions.entry(current).or_default().push(found.trim_end_matches('"').to_string());
        }
    }
    versions
}

#[test]
fn the_o_18_ignores_hold_only_for_the_reviewed_tree() {
    let deny = std::fs::read_to_string(root().join("deny.toml")).unwrap();
    if !IGNORES.iter().any(|id| deny.contains(id)) {
        return;
    }
    let versions = locked_versions();
    let reviewed = [
        ("opaque-ke", "4.0.1"),
        ("voprf", "0.5.0"),
        ("elliptic-curve", "0.13.8"),
        ("crypto-bigint", "0.5.5"),
        ("curve25519-dalek", "4.1.3"),
    ];
    for (name, version) in reviewed {
        assert_eq!(
            versions.get(name),
            Some(&vec![version.to_string()]),
            "{name} changed: re-justify the deny.toml ignores"
        );
    }
    for unreviewed in ["p256", "p384", "p521", "ecdsa", "ed25519-dalek", "rfc6979"] {
        assert!(!versions.contains_key(unreviewed), "{unreviewed} is in the tree: crypto-bigint may now be called");
    }
    let manifest = std::fs::read_to_string(root().join("crates/sync/Cargo.toml")).unwrap();
    let opaque = manifest.lines().find(|line| line.starts_with("opaque-ke")).unwrap();
    assert!(
        opaque.contains(r#"default-features = false, features = ["ristretto255"] }"#),
        "opaque-ke must keep the ristretto255 feature only: {opaque}"
    );
    let rustc = std::process::Command::new(std::env::var("RUSTC").unwrap_or_else(|_| "rustc".into()))
        .arg("-V")
        .output()
        .unwrap();
    let version = String::from_utf8(rustc.stdout).unwrap();
    assert!(
        !version.contains("nightly") && !version.contains("-dev"),
        "a nightly compiler enables the AVX-512 backend: {version}"
    );
    for flags in ["RUSTFLAGS", "CARGO_ENCODED_RUSTFLAGS"] {
        let value = std::env::var(flags).unwrap_or_default();
        assert!(!value.contains("curve25519_dalek_backend"), "{flags} selects a curve25519-dalek backend: {value}");
    }
}

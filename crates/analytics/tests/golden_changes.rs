#![allow(clippy::unwrap_used, clippy::expect_used)]

use std::fs;
use std::path::PathBuf;
use std::process::Command;

const BASE_COMMIT: &str = "c6f357c";
const GOLDENS: &str = "tests/fixtures/goldens";
const REPO_ROOT: &str = "../..";

struct LineChange {
    line: usize,
    old: &'static str,
    new: &'static str,
}

const HALF_CHANGES: [(&str, LineChange); 6] = [
    (
        "analyze-all.json",
        LineChange { line: 1431, old: "   \"avg_per_tx\": 570.8449999999999,", new: "   \"avg_per_tx\": 570.845," },
    ),
    (
        "analyze-all.json",
        LineChange { line: 2615, old: "   \"avg_per_tx\": 81.41499999999999,", new: "   \"avg_per_tx\": 81.415," },
    ),
    (
        "analyze-all.json",
        LineChange { line: 11999, old: "   \"avg30\": 2940.2549999999997", new: "   \"avg30\": 2940.255" },
    ),
    (
        "analyze-all.json",
        LineChange { line: 12557, old: "   \"avg30\": 1586.8349999999998", new: "   \"avg30\": 1586.835" },
    ),
    (
        "analyze-2025.json",
        LineChange { line: 1559, old: "   \"avg_per_tx\": 81.41499999999999,", new: "   \"avg_per_tx\": 81.415," },
    ),
    (
        "analyze-last-90-days.json",
        LineChange { line: 1811, old: "   \"avg30\": 1586.8349999999998", new: "   \"avg30\": 1586.835" },
    ),
];

fn repo() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join(REPO_ROOT)
}

fn base_commit_available() -> bool {
    Command::new("git")
        .args(["cat-file", "-e", &format!("{BASE_COMMIT}^{{commit}}")])
        .current_dir(repo())
        .output()
        .is_ok_and(|output| output.status.success())
}

fn current_golden(name: &str) -> String {
    fs::read_to_string(repo().join(GOLDENS).join(name)).unwrap()
}

#[test]
fn goldens_hold_the_six_exact_halves() {
    for (file, change) in &HALF_CHANGES {
        let golden = current_golden(file);
        let line = golden.split('\n').nth(change.line - 1).unwrap();
        assert_eq!(line, change.new, "{file}:{}", change.line);
        assert!(!golden.contains(change.old.trim()), "{file} still holds {}", change.old.trim());
    }
}

fn base_golden(name: &str) -> String {
    let output = Command::new("git")
        .arg("show")
        .arg(format!("{BASE_COMMIT}:{GOLDENS}/{name}"))
        .current_dir(repo())
        .output()
        .unwrap();
    assert!(output.status.success(), "git show failed for {name}");
    String::from_utf8(output.stdout).unwrap()
}

fn golden_names() -> Vec<String> {
    let mut names: Vec<String> = fs::read_dir(repo().join(GOLDENS))
        .unwrap()
        .map(|entry| entry.unwrap().file_name().to_string_lossy().into_owned())
        .filter(|name| name.ends_with(".json"))
        .collect();
    names.sort();
    names
}

fn expected_from_base(name: &str, base: &str) -> String {
    let mut lines: Vec<String> = base.split('\n').map(str::to_string).collect();
    for (file, change) in HALF_CHANGES.iter().filter(|(file, _)| *file == name) {
        let index = change.line - 1;
        assert_eq!(lines[index], change.old, "{file}:{} is not the expected base line", change.line);
        lines[index] = change.new.to_string();
    }
    lines.join("\n")
}

#[test]
fn goldens_differ_from_the_base_commit_only_by_the_listed_values() {
    if !base_commit_available() {
        eprintln!("skipped: commit {BASE_COMMIT} is not in this checkout, so only the six listed lines were checked");
        return;
    }
    let names = golden_names();
    assert_eq!(names.len(), 15);
    for name in names {
        let base = base_golden(&name);
        let current = current_golden(&name);
        assert!(
            current == expected_from_base(&name, &base),
            "{name} differs from {BASE_COMMIT} outside the listed changes"
        );
    }
}

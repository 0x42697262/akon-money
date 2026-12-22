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

struct Swap {
    first: usize,
    second: usize,
    length: usize,
}

const HALF_CHANGES: [(&str, LineChange); 6] = [
    ("analyze-all.json", LineChange { line: 1431, old: "   \"avg_per_tx\": 570.8449999999999,", new: "   \"avg_per_tx\": 570.845," }),
    ("analyze-all.json", LineChange { line: 2615, old: "   \"avg_per_tx\": 81.41499999999999,", new: "   \"avg_per_tx\": 81.415," }),
    ("analyze-all.json", LineChange { line: 11999, old: "   \"avg30\": 2940.2549999999997", new: "   \"avg30\": 2940.255" }),
    ("analyze-all.json", LineChange { line: 12557, old: "   \"avg30\": 1586.8349999999998", new: "   \"avg30\": 1586.835" }),
    ("analyze-2025.json", LineChange { line: 1559, old: "   \"avg_per_tx\": 81.41499999999999,", new: "   \"avg_per_tx\": 81.415," }),
    ("analyze-last-90-days.json", LineChange { line: 1811, old: "   \"avg30\": 1586.8349999999998", new: "   \"avg30\": 1586.835" }),
];

const GROWTH_SWAP: (&str, Swap) = ("analyze-all.json", Swap { first: 8242, second: 8252, length: 8 });

fn repo() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join(REPO_ROOT)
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
    if GROWTH_SWAP.0 == name {
        let swap = &GROWTH_SWAP.1;
        let first: Vec<String> = lines[swap.first - 1..swap.first - 1 + swap.length].to_vec();
        let second: Vec<String> = lines[swap.second - 1..swap.second - 1 + swap.length].to_vec();
        assert!(first[0].contains("\"Subscriptions\"") && second[0].contains("\"Savings\""));
        lines.splice(swap.second - 1..swap.second - 1 + swap.length, first);
        lines.splice(swap.first - 1..swap.first - 1 + swap.length, second);
    }
    lines.join("\n")
}

#[test]
fn goldens_differ_from_the_base_commit_only_by_the_listed_values() {
    let names = golden_names();
    assert_eq!(names.len(), 15);
    for name in names {
        let base = base_golden(&name);
        let current = fs::read_to_string(repo().join(GOLDENS).join(&name)).unwrap();
        assert!(current == expected_from_base(&name, &base), "{name} differs from {BASE_COMMIT} outside the listed changes");
    }
}

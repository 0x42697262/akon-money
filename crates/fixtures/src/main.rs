use std::path::PathBuf;
use std::process::ExitCode;

use fixtures::output::{default_dir, write_all};

fn main() -> ExitCode {
    let dir = std::env::args()
        .nth(1)
        .map(PathBuf::from)
        .unwrap_or_else(default_dir);
    match write_all(&dir) {
        Ok(summary) => {
            println!(
                "wrote {}: {} expenses, {} tags, {} app_state rows",
                dir.display(),
                summary.expenses,
                summary.tags,
                summary.app_state
            );
            ExitCode::SUCCESS
        }
        Err(error) => {
            eprintln!("fixture generation failed: {error}");
            ExitCode::FAILURE
        }
    }
}

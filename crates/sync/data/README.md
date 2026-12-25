# Bundled data of the sync crate

## `passphrase-blocklist.txt`

The offline passphrase blocklist of `docs/sync-protocol.md` §13 (O-20). One entry per line, every
entry NFC-normalized and lowercased (Rust `str::to_lowercase`), 12 to 256 code points, distinct,
sorted by UTF-8 bytes. `crates/sync/src/passphrase.rs` checks that shape in a test.

- **Source:** `Passwords/Common-Credentials/xato-net-10-million-passwords-1000000.txt` from
  SecLists (<https://github.com/danielmiessler/SecLists>), repository head
  `66bc23da38eb2bac96c8e0d8b4c661069cfc2355`, file last changed in commit
  `c205c36a445bff37f8e58a9ec829105cd4975c58`; the downloaded file's SHA-256 is
  `424a3e03a17df0a2bc2b3ca749d81b04e79d59cb7aeec8876a5a3f308d0caf51` (1,000,000 lines).
  The list is the most common million of Mark Burnett's ten million passwords (xato.net, 2015).
- **License:** SecLists is MIT-licensed ("Copyright (c) 2018 Daniel Miessler"), which allows
  bundling in a private repository and an APK; an APK that ships it carries the MIT notice.
- **Derivation:** every line decoded as UTF-8, normalized to NFC, lowercased, normalized to NFC
  again; only entries of 12 to 256 code points are kept (anything shorter is already refused by
  `PASSPHRASE_MIN_CODE_POINTS`); duplicates removed; sorted by bytes.
- **Size:** 46,146 entries, 674,833 bytes.

## `passphrase-blocklist-folded.txt`

The same entries in the folded form the blocklist comparison uses (`folded` in
`crates/sync/src/passphrase.rs`: NFKC, lowercase, NFKC, without whitespace and default-ignorable or
format characters, without trailing non-alphanumerics), sorted by bytes, distinct and non-empty:
46,140 entries, 674,369 bytes. Generated from `passphrase-blocklist.txt`, never edited by hand: the
test `the_committed_folded_list_is_the_fold_of_the_bundled_list` fails when it is stale and
`AKON_WRITE_FOLDED_BLOCKLIST=1` regenerates it. It is compiled in so the first check pays no folding
cost (about 450 ms on the host when it was folded at run time; 62 µs now, dev build).

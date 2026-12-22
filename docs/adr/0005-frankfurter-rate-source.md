# 0005. Frankfurter (ECB) as the exchange-rate source

- Status: accepted
- Recorded from: `5fef75f`, `3c1294d`, `5b1db05`, `616683b` (2026-11-15 to 2026-11-17), `README.md`

## Context

Multi-currency expenses (ADR 0002) need a rate per currency pair and date. Reason for choosing
Frankfurter over other providers: not recorded.

## Decision

- `:data` fetches rates from `https://api.frankfurter.dev/v1`
  (`apps/android/data/src/main/kotlin/com/wineff/akonmoney/data/DataConstants.kt`), which serves
  European Central Bank reference rates.
- Only the currency pair and the date leave the device (`README.md`).
- A rate fetched online is stored with source `ecb`. When no published rate exists yet the expense
  keeps a provisional rate (`ecb_provisional`), shown as rate pending, and provisional rates are
  refreshed on foreground, at most once a day (`3c1294d`, `5b1db05`).
- Online rates can be turned off in Currency settings (`akon-money:online-rates:v1`); manual
  rates use source `manual`.

## Consequences

- The app needs the INTERNET permission, and it is the only network traffic.
- Expenses entered offline or before the ECB publishes stay provisional until a later refresh.
- `FrankfurterLiveTest` (`apps/android/data/src/androidTest`) checks the real USD→PHP rate on an
  emulator with network (`616683b`).
- Details of the request and response are in `docs/facts.md`.

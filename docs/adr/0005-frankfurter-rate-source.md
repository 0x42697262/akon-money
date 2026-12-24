# 0005. Frankfurter (ECB) as the exchange-rate source

- Status: accepted; superseded in part by [0029](0029-server-model-e2ee-op-log-sync.md) (once
  sync is on, the rate fetch is no longer the only network traffic, and encrypted expense data
  leaves the device)
- Recorded from: `5fef75f`, `3c1294d`, `5b1db05`, `616683b` (2026-11-15 to 2026-11-17), `README.md`

## Context

Multi-currency expenses (ADR 0002) need a rate per currency pair and date. Reason for choosing
Frankfurter over other providers: not recorded.

## Decision

- `:data` fetches rates from the ECB provider route of the Frankfurter `/v2` API,
  `https://api.frankfurter.dev/v2/providers/ecb/rate/{BASE}/{QUOTE}?date=`
  (`apps/android/data/src/main/kotlin/com/wineff/akonmoney/data/DataConstants.kt`), which serves
  European Central Bank reference rates. Until the `/v2` move it used `https://api.frankfurter.dev/v1`,
  which is deprecated. The unscoped `/v2` routes serve a blend of many providers instead of ECB
  rates, so the provider scope is part of this decision (`docs/facts.md` F-43, F-44).
- Only the currency pair and the date leave the device (`README.md`).
- A rate fetched online is stored with source `ecb`. For an expense dated today or later whose
  latest published rate is from an earlier date, the rate is provisional (`ecb_provisional`) and
  the row shows rate pending (`RateRules.originOf` in `data/rates/RateSource.kt`).
- Provisional rates are refreshed when the app comes to the foreground, at most once a day per
  app process (`ProvisionalRateRefresher`, `3c1294d`, `5b1db05`).
- With no usable rate (offline and nothing saved for that day, or a currency the ECB does not
  publish) the editor asks for a manual rate.
- Online rates can be turned off in Currency settings (`akon-money:online-rates:v1`); manual
  rates use source `manual` and are never refreshed.

## Consequences

- The app needs the INTERNET permission, and it is the only network traffic.
- Expenses dated today stay provisional until a refresh after the ECB publishes.
- Expenses entered offline without a saved rate carry a manual rate, which no refresh replaces.
- `FrankfurterLiveTest` (`apps/android/data/src/androidTest`) checks the real USD→PHP rate on an
  emulator with network (`616683b`).
- Details of the request and response are in `docs/facts.md`.

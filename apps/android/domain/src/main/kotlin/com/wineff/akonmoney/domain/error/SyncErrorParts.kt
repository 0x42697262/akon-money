package com.wineff.akonmoney.domain.error

enum class SyncTamperCheck { SeqGap, Rollback, DeviceSeq, OwnOps, Header, Aead }

enum class SyncEntityKind { Expense, Tag, Setting, Rate }

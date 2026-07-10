// App-wide user preferences, persisted to localStorage.

import { defineStore } from "pinia";
import { boolCodec, useLocalStorageRef } from "../composables/useLocalStorageRef";

export const useSettingsStore = defineStore("settings", () => {
  // Historical "1"/"0" storage format — keys and values must stay compatible
  // with what's already on users' devices.
  const showTransactionIds = useLocalStorageRef(
    "akon-money.showTransactionIds",
    false,
    { codec: boolCodec }
  );
  const modifiableTagIds = useLocalStorageRef(
    "akon-money.modifiableTagIds",
    false,
    { codec: boolCodec }
  );

  return { showTransactionIds, modifiableTagIds };
});

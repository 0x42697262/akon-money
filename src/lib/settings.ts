import { ref, watch } from "vue";

const SHOW_TRANSACTION_IDS_KEY = "akon-money.showTransactionIds";
const MODIFIABLE_TAG_IDS_KEY = "akon-money.modifiableTagIds";

function readBool(key: string): boolean {
  return window.localStorage.getItem(key) === "1";
}

export const showTransactionIds = ref(readBool(SHOW_TRANSACTION_IDS_KEY));
export const modifiableTagIds = ref(readBool(MODIFIABLE_TAG_IDS_KEY));

watch(showTransactionIds, (value) => {
  window.localStorage.setItem(SHOW_TRANSACTION_IDS_KEY, value ? "1" : "0");
});

watch(modifiableTagIds, (value) => {
  window.localStorage.setItem(MODIFIABLE_TAG_IDS_KEY, value ? "1" : "0");
});

const { NativeModules, Platform } = require('react-native');

function nativeModule() {
  if (Platform.OS !== 'android') throw new Error('KoruSync supports Android only');
  const module = NativeModules.KoruSync;
  if (!module) throw new Error('KoruSync native module is unavailable; rebuild the Android app');
  return module;
}

class KoruSync {
  constructor(accountId) {
    if (typeof accountId !== 'string' || !accountId.trim()) throw new Error('accountId is required');
    this.accountId = accountId;
  }

  open({ baseUrl, bearerToken = '' }) {
    return nativeModule().open(this.accountId, baseUrl, bearerToken);
  }

  all(collection) { return nativeModule().all(this.accountId, collection); }
  get(collection, id) { return nativeModule().get(this.accountId, collection, id); }
  refresh(collection) { return nativeModule().refresh(this.accountId, collection); }
  refreshAll() { return nativeModule().refreshAll(this.accountId); }
  invalidate(collection) { return nativeModule().invalidate(this.accountId, collection); }
  close() { return nativeModule().close(this.accountId); }
  clearAccount() { return nativeModule().clearAccount(this.accountId); }
}

module.exports = { KoruSync };

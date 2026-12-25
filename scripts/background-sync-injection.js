(function () {
  if (window.__farshadBackgroundSyncInstalled) return;
  window.__farshadBackgroundSyncInstalled = true;

  var bridge = window.AndroidBridge;
  if (!bridge || typeof bridge.queueBackgroundSync !== 'function') return;

  var settingKeys = (typeof FARSHAD_SETTINGS !== 'undefined' && FARSHAD_SETTINGS)
    ? Object.keys(FARSHAD_SETTINGS).map(function (key) { return FARSHAD_SETTINGS[key]; })
    : [];
  var applyingExtras = false;
  var queueTimer = null;
  var queuePromise = null;
  var lastQueueId = '';
  var pendingState = null;
  try { lastQueueId = localStorage.getItem('farshad_bg_queue_id') || ''; } catch (e) {}

  function readJson(key, fallback) {
    try {
      var value = localStorage.getItem(key);
      return value == null ? fallback : JSON.parse(value);
    } catch (e) {
      return fallback;
    }
  }

  function snapshotExtras() {
    var settings = {};
    settingKeys.forEach(function (key) {
      try {
        var value = localStorage.getItem(key);
        if (value !== null) settings[key] = value;
      } catch (e) {}
    });
    var themeMode = null;
    try { themeMode = localStorage.getItem('water-accounting-theme-mode'); } catch (e) {}
    return {
      notices: readJson('farshad_notices_v1', { items: [], show: true, blink: false }),
      reminders: readJson('farshad_reminder_v1', []),
      settings: settings,
      themeMode: themeMode
    };
  }

  function validateExtras(data) {
    if (!data) return;
    if (data.notices !== undefined
        && (!data.notices || typeof data.notices !== 'object'
          || !Array.isArray(data.notices.items))) {
      throw new Error('اطلاعیه‌های پشتیبان ابری معتبر نیستند.');
    }
    if (data.reminders !== undefined && !Array.isArray(data.reminders)) {
      throw new Error('یادآورهای پشتیبان ابری معتبر نیستند.');
    }
    if (data.settings !== undefined
        && (!data.settings || typeof data.settings !== 'object'
          || Array.isArray(data.settings))) {
      throw new Error('تنظیمات پشتیبان ابری معتبر نیستند.');
    }
    if (data.themeMode !== undefined && data.themeMode !== null
        && data.themeMode !== 'dark' && data.themeMode !== 'light') {
      throw new Error('تم پشتیبان ابری معتبر نیست.');
    }
  }

  function applyExtras(data) {
    applyingExtras = true;
    try {
      if (data.notices !== undefined) {
        localStorage.setItem('farshad_notices_v1', JSON.stringify(data.notices));
      }
      if (data.reminders !== undefined) {
        localStorage.setItem('farshad_reminder_v1', JSON.stringify(data.reminders));
      }
      if (data.settings !== undefined) {
        settingKeys.forEach(function (key) {
          if (Object.prototype.hasOwnProperty.call(data.settings, key)) {
            localStorage.setItem(key, String(data.settings[key]));
          } else {
            localStorage.removeItem(key);
          }
        });
      }
      if (data.themeMode !== undefined) {
        var mode = data.themeMode === 'dark' ? 'dark' : 'light';
        localStorage.setItem('water-accounting-theme-mode', mode);
        if (typeof window.setAppThemeMode === 'function') window.setAppThemeMode(mode);
      }
      if (typeof applySettings === 'function') applySettings();
      if (typeof loadSettingsPage === 'function') loadSettingsPage();
      if (typeof window.__farshadRenderNotices === 'function') {
        window.__farshadRenderNotices();
      }
      if (typeof window.__farshadRenderReminders === 'function') {
        window.__farshadRenderReminders();
      }
    } finally {
      applyingExtras = false;
    }
  }

  if (typeof cloudLocalSnapshot === 'function') {
    var originalLocalSnapshot = cloudLocalSnapshot;
    cloudLocalSnapshot = function () {
      var snapshot = originalLocalSnapshot();
      var extras = snapshotExtras();
      snapshot.notices = extras.notices;
      snapshot.reminders = extras.reminders;
      snapshot.settings = extras.settings;
      snapshot.themeMode = extras.themeMode;
      return snapshot;
    };
  }

  if (typeof cloudApplySnapshot === 'function') {
    var originalApplySnapshot = cloudApplySnapshot;
    cloudApplySnapshot = async function (data) {
      validateExtras(data);
      var hasExtras = !!data && (data.notices !== undefined
        || data.reminders !== undefined
        || data.settings !== undefined
        || data.themeMode !== undefined);
      var previousExtras = hasExtras ? snapshotExtras() : null;
      await originalApplySnapshot(data);
      if (!hasExtras) return;
      try {
        applyExtras(data);
      } catch (e) {
        try { applyExtras(previousExtras); } catch (rollbackError) {}
        throw e;
      }
    };
  }

  function hashText(text) {
    var hash = 2166136261;
    for (var i = 0; i < text.length; i++) {
      hash ^= text.charCodeAt(i);
      hash = Math.imul(hash, 16777619);
    }
    return (hash >>> 0).toString(16);
  }

  async function buildAndQueue() {
    if (window.cloudRestoreInProgress || applyingExtras) return false;
    if (typeof autoSyncOn === 'function' && !autoSyncOn()) {
      if (lastQueueId) bridge.clearBackgroundSync(lastQueueId);
      try { localStorage.removeItem('farshad_bg_dirty'); } catch (e) {}
      return false;
    }
    var user = window.fbAuth && fbAuth.currentUser;
    if (!user || typeof invoicePhotoGetAll !== 'function'
        || typeof cloudLocalSnapshot !== 'function'
        || typeof cloudSeenKey !== 'function') {
      return false;
    }

    var photoItems = await invoicePhotoGetAll();
    var capChars = 8 * 1024 * 1024;
    var totalPhotoChars = photoItems.reduce(function (sum, photo) {
      return sum + (typeof photo.dataUrl === 'string' ? photo.dataUrl.length : 0);
    }, 0);
    var photosToSync = photoItems;
    var skippedPhotos = 0;
    if (totalPhotoChars > capChars) {
      var used = 0;
      var picked = [];
      for (var i = photoItems.length - 1; i >= 0; i--) {
        var length = typeof photoItems[i].dataUrl === 'string'
          ? photoItems[i].dataUrl.length : 0;
        if (used + length > capChars) break;
        picked.unshift(photoItems[i]);
        used += length;
      }
      photosToSync = picked;
      skippedPhotos = photoItems.length - picked.length;
    }
    var photos = photosToSync.map(function (photo) {
      return {
        id: String(photo.id),
        serviceId: String(photo.serviceId || photo.id),
        dataUrl: photo.dataUrl
      };
    });
    var photoChars = photos.reduce(function (sum, photo) {
      return sum + (typeof photo.dataUrl === 'string' ? photo.dataUrl.length : 0);
    }, 0);
    var payload = {
      schemaVersion: APP_DATA_VERSION,
      snapshot: cloudLocalSnapshot(),
      invoicePhotos: photos
    };
    var payloadJson = JSON.stringify(payload);
    var queueId = hashText(payloadJson) + '-' + payloadJson.length;
    var expectedState = '';
    try { expectedState = localStorage.getItem(cloudSeenKey(user.uid)) || ''; } catch (e) {}
    var meta = {
      queueId: queueId,
      uid: user.uid,
      expectedState: expectedState,
      photoCount: photos.length,
      photoChars: photoChars,
      skippedPhotos: skippedPhotos,
      totalPhotos: photoItems.length,
      queuedAt: Date.now()
    };
    var queued = bridge.queueBackgroundSync(payloadJson, JSON.stringify(meta));
    if (queued) {
      lastQueueId = queueId;
      try {
        localStorage.setItem('farshad_bg_queue_id', queueId);
        localStorage.removeItem('farshad_bg_dirty');
      } catch (e) {}
    }
    return !!queued;
  }

  window.queueBackgroundSyncNow = function () {
    if (queuePromise) return queuePromise;
    queuePromise = buildAndQueue()
      .catch(function () { return false; })
      .finally(function () { queuePromise = null; });
    return queuePromise;
  };

  function scheduleQueue(delay) {
    clearTimeout(queueTimer);
    queueTimer = setTimeout(function () {
      window.queueBackgroundSyncNow();
    }, typeof delay === 'number' ? delay : 700);
  }

  if (typeof scheduleCloudSync === 'function') {
    var originalScheduleCloudSync = scheduleCloudSync;
    scheduleCloudSync = function (delay) {
      originalScheduleCloudSync(delay);
      scheduleQueue(Math.min(typeof delay === 'number' ? delay : 1500, 700));
    };
  }

  if (typeof syncCloud === 'function') {
    var originalSyncCloud = syncCloud;
    syncCloud = async function (manual) {
      var user = window.fbAuth && fbAuth.currentUser;
      var beforeQueueId = lastQueueId;
      var beforeSeen = '';
      if (user && typeof cloudSeenKey === 'function') {
        try { beforeSeen = localStorage.getItem(cloudSeenKey(user.uid)) || ''; } catch (e) {}
      }
      var result = await originalSyncCloud(manual);
      if (user && typeof cloudSeenKey === 'function') {
        var afterSeen = '';
        try { afterSeen = localStorage.getItem(cloudSeenKey(user.uid)) || ''; } catch (e) {}
        if (afterSeen && afterSeen !== beforeSeen) {
          if (lastQueueId === beforeQueueId) {
            if (beforeQueueId) bridge.clearBackgroundSync(beforeQueueId);
            try { localStorage.removeItem('farshad_bg_dirty'); } catch (e) {}
          } else {
            scheduleQueue(300);
          }
        }
      }
      return result;
    };
  }

  if (typeof googleSignOut === 'function') {
    var originalGoogleSignOut = googleSignOut;
    googleSignOut = async function () {
      try {
        if (typeof bridge.clearBackgroundSyncAndSignOut === 'function') {
          bridge.clearBackgroundSyncAndSignOut();
        }
      } catch (e) {}
      return originalGoogleSignOut();
    };
  }

  var relevantKeys = {};
  [
    'waterServiceLedger_v1',
    'waterServiceCategories_v1',
    'waterServiceCategoryAliases_v1',
    'farshad_notes_v1',
    'farshad_transactions_v1',
    'farshad_notices_v1',
    'farshad_reminder_v1',
    'waterServiceCustomers_v1',
    'waterServiceCustomerPhones_v1',
    'water-accounting-theme-mode'
  ].concat(settingKeys).forEach(function (key) { relevantKeys[key] = true; });

  function mirrorLedger() {
    try {
      if (typeof bridge.setLedgerMirror === 'function') {
        bridge.setLedgerMirror(localStorage.getItem('waterServiceLedger_v1') || '[]');
      }
    } catch (e) {}
  }
  mirrorLedger();

  function markDirty(key) {
    if (String(key) === 'waterServiceLedger_v1') mirrorLedger();
    if (!relevantKeys[String(key)] || window.cloudRestoreInProgress || applyingExtras) return;
    try { localStorage.setItem('farshad_bg_dirty', '1'); } catch (e) {}
    scheduleQueue(700);
  }

  try {
    var originalSetItem = Storage.prototype.setItem;
    var originalRemoveItem = Storage.prototype.removeItem;
    Storage.prototype.setItem = function (key, value) {
      originalSetItem.call(this, key, value);
      if (this === localStorage) markDirty(key);
    };
    Storage.prototype.removeItem = function (key) {
      originalRemoveItem.call(this, key);
      if (this === localStorage) markDirty(key);
    };
  } catch (e) {}

  function applyBackgroundState(state) {
    if (!state) return;
    var user = window.fbAuth && fbAuth.currentUser;
    if (!user) {
      pendingState = state;
      return;
    }
    pendingState = null;
    if (state.lastUploadedGeneration && typeof cloudSeenKey === 'function') {
      try {
        localStorage.setItem(cloudSeenKey(user.uid), state.lastUploadedGeneration);
      } catch (e) {}
      if (state.queuedQueueId) {
        scheduleQueue(500);
      } else if (lastQueueId === state.lastUploadedQueueId) {
        lastQueueId = '';
        try {
          localStorage.removeItem('farshad_bg_queue_id');
          localStorage.removeItem('farshad_bg_dirty');
        } catch (e) {}
      }
    }
    if ((state.state === 'conflict' || state.state === 'needs_sign_in')
        && state.message && typeof setCloudStatus === 'function') {
      setCloudStatus(state.message);
    }
  }

  window.onBackgroundSyncState = function (stateJson) {
    try {
      applyBackgroundState(typeof stateJson === 'string'
        ? JSON.parse(stateJson) : stateJson);
    } catch (e) {}
  };

  if (window.fbAuth && typeof fbAuth.onAuthStateChanged === 'function') {
    fbAuth.onAuthStateChanged(function (user) {
      if (!user) return;
      if (pendingState) applyBackgroundState(pendingState);
      mirrorLedger();
      // Always queue once after sign-in so a payload template exists for
      // closed-app widget ticks to update and upload without opening the app.
      scheduleQueue(1000);
    });
  }

  document.addEventListener('visibilitychange', function () {
    if (document.hidden) window.queueBackgroundSyncNow();
  });
  window.addEventListener('pagehide', function () {
    window.queueBackgroundSyncNow();
  });

  if (typeof bridge.getBackgroundSyncState === 'function') {
    try { window.onBackgroundSyncState(bridge.getBackgroundSyncState()); } catch (e) {}
  }
})();

import re
from pathlib import Path

path = Path("index.html")
html = path.read_text(encoding="utf-8")

# Keep the Android connection tab visually consistent with the rest of the app.
green_tab = '<button class="tab" data-page="cloud" style="background:linear-gradient(135deg,#145d43,#073d2b);border-color:#28dc79;font-weight:bold">☁️ اتصال گوگل</button>'
plain_tab = '<button class="tab" data-page="cloud">☁️ اتصال گوگل</button>'
if green_tab in html:
    html = html.replace(green_tab, plain_tab, 1)

# Remove a literal escaped newline that WebView displays as stray text.
escaped_style_prefix = r'\n<style id="persian-dialog-style">'
if escaped_style_prefix in html:
    html = html.replace(escaped_style_prefix, '<style id="persian-dialog-style">', 1)
if escaped_style_prefix in html:
    raise SystemExit("Visible escaped newline remains before Persian dialog styles.")

# The report text action copies the complete report directly to Android clipboard.
# The backup action still uses Android's document picker to create a JSON backup.
old_backup = "function backupData(){downloadText('backup-hesab-ab.json',JSON.stringify({version:2,records,customers:JSON.parse(localStorage.getItem('waterServiceCustomers_v1')||'[]'),customerPhones:customerPhones},null,2))}"
new_backup = "function backupData(){const data=JSON.stringify({version:2,records,customers:JSON.parse(localStorage.getItem('waterServiceCustomers_v1')||'[]'),customerPhones:customerPhones},null,2);if(window.AndroidBridge&&typeof window.AndroidBridge.saveTextFile==='function'){window.AndroidBridge.saveTextFile('backup-hesab-ab.json',data,'application/json');return}downloadText('backup-hesab-ab.json',data)}"
if old_backup in html:
    html = html.replace(old_backup, new_backup, 1)


# Keep the existing farshad-custom-dropdowns-v12 implementation as the single
# dropdown renderer. A second custom renderer wraps each select again and
# produces duplicate controls, so do not inject another select UI.

# Remove the redundant second Firebase initialization. The earlier startup
# block already initializes Firebase from the saved configuration (or default).
duplicate_firebase_init = "try{const c=DEFAULT_FIREBASE_CONFIG;localStorage.setItem('waterFirebaseConfig_v1',JSON.stringify(c));initFirebase(c)}catch(e){setCloudStatus('راه‌اندازی Firebase ناموفق بود: '+e.message)}"
duplicate_firebase_count = html.count(duplicate_firebase_init)
if duplicate_firebase_count > 1:
    raise SystemExit(f"Expected at most one redundant Firebase initialization block; found {duplicate_firebase_count}. Refusing an unsafe patch.")
if duplicate_firebase_count == 1:
    html = html.replace(duplicate_firebase_init, "", 1)

# Avoid temporal-dead-zone failures if Android/WebView invokes a Firebase callback
# while the global config binding is being initialized in a later script block.
if "const DEFAULT_FIREBASE_CONFIG=" in html:
    html = html.replace("const DEFAULT_FIREBASE_CONFIG=", "var DEFAULT_FIREBASE_CONFIG=", 1)

# V16 fixes: native Android contacts/gallery actions, image rotation/sharing,
# ignored-service layout, Firebase bridge scope, and scrollable select dialogs.
def replace_once(old, new, label):
    global html
    count = html.count(old)
    if count != 1:
        raise SystemExit(f"Expected one {label} anchor, found {count}; refusing a partial patch.")
    html = html.replace(old, new, 1)

firebase_bridge_old = "fbAuth=fbApp.auth();   fbDb=fbApp.firestore();   try{fbStorage=fbApp.storage()}catch(storageError){fbStorage=null}   window.cloudReady=!!(fbAuth&&fbDb);"
firebase_bridge_new = "fbAuth=fbApp.auth();   fbDb=fbApp.firestore();   window.fbAuth=fbAuth;window.fbDb=fbDb;   try{fbStorage=fbApp.storage()}catch(storageError){fbStorage=null}   window.cloudReady=!!(fbAuth&&fbDb);"
firebase_bridge_old_multiline = "  fbAuth=fbApp.auth();\n  fbDb=fbApp.firestore();\n  try{fbStorage=fbApp.storage()}catch(storageError){fbStorage=null}\n  window.cloudReady=!!(fbAuth&&fbDb);"
firebase_bridge_new_multiline = "  fbAuth=fbApp.auth();\n  fbDb=fbApp.firestore();\n  window.fbAuth=fbAuth;window.fbDb=fbDb;\n  try{fbStorage=fbApp.storage()}catch(storageError){fbStorage=null}\n  window.cloudReady=!!(fbAuth&&fbDb);"
if html.count(firebase_bridge_old) == 1:
    html = html.replace(firebase_bridge_old, firebase_bridge_new, 1)
elif html.count(firebase_bridge_new) == 1:
    pass
elif html.count(firebase_bridge_old_multiline) == 1:
    html = html.replace(firebase_bridge_old_multiline, firebase_bridge_new_multiline, 1)
elif html.count(firebase_bridge_new_multiline) == 1:
    pass
elif "window.fbAuth=fbAuth;window.fbDb=fbDb;" in html and "fbAuth=fbApp.auth();" in html and "fbDb=fbApp.firestore();" in html:
    pass
else:
    raise SystemExit("Firebase initialization anchor changed unexpectedly; refusing an unsafe patch.")

old_contact = "async function pickCustomerContact(){if(!('contacts' in navigator)||typeof navigator.contacts.select!=='function'){alert('انتخاب مستقیم مخاطب در این مرورگر پشتیبانی نمی‌شود. نام و شماره را دستی وارد کن؛ برنامه برای دفعات بعد شماره را به خاطر می‌سپارد.');return}try{const contacts=await navigator.contacts.select(['name','tel'],{multiple:false});if(!contacts||!contacts.length)return;const c=contacts[0],name=(c.name&&c.name[0]||'').trim(),phone=(c.tel&&c.tel[0]||'').trim();if(name)$('customer').value=name;if(phone)$('customerPhone').value=phone;$('customerPhone').dataset.edited='1';if(name&&phone)rememberCustomerPhone(name,phone);updatePreview()}catch(e){if(e&&e.name!=='AbortError')alert('مخاطب انتخاب نشد. می‌توانی نام و شماره را دستی وارد کنی.')}}"
new_contact = "async function pickCustomerContact(){if(window.AndroidBridge&&typeof window.AndroidBridge.pickContact==='function'){window.onNativeContactPicked=(name,phone)=>{if(name)$('customer').value=name;if(phone)$('customerPhone').value=phone;$('customerPhone').dataset.edited='1';if(name&&phone)rememberCustomerPhone(name,phone);updatePreview()};window.AndroidBridge.pickContact();return}if(!('contacts' in navigator)||typeof navigator.contacts.select!=='function'){alert('انتخاب مخاطب در این مرورگر پشتیبانی نمی‌شود.');return}try{const contacts=await navigator.contacts.select(['name','tel'],{multiple:false});if(!contacts||!contacts.length)return;const c=contacts[0],name=(c.name&&c.name[0]||'').trim(),phone=(c.tel&&c.tel[0]||'').trim();if(name)$('customer').value=name;if(phone)$('customerPhone').value=phone;$('customerPhone').dataset.edited='1';if(name&&phone)rememberCustomerPhone(name,phone);updatePreview()}catch(e){if(e&&e.name!=='AbortError')alert('مخاطب انتخاب نشد.')}}"
if old_contact in html:
    replace_once(old_contact,new_contact,"native contact picker")
elif "window.AndroidBridge.pickContact" not in html:
    raise SystemExit("Native contact picker anchor missing.")

old_gallery_picker = "function invoicePhotoOpenGallery(){$('invoicePhotoGallery').click()}"
new_gallery_picker = "function invoicePhotoOpenGallery(){if(window.AndroidBridge&&typeof window.AndroidBridge.setInvoicePickerMode==='function')window.AndroidBridge.setInvoicePickerMode('gallery');$('invoicePhotoGallery').click()}"
if old_gallery_picker in html:
    html = html.replace(old_gallery_picker, new_gallery_picker)
elif "setInvoicePickerMode('gallery')" not in html:
    raise SystemExit("Gallery picker anchor missing.")


# Keep date and ignored badge in a predictable order even when the service is ignored.
html += '\n<style id="ignored-service-date-order-v16">.service-title .service-title-name{order:1;flex:1 1 100%}.service-title .service-date{order:2;margin-inline-start:auto}.service-title .ignored-tag{order:3;flex:0 0 auto}#appSelectOptions{overflow-y:auto;-webkit-overflow-scrolling:touch;touch-action:pan-y;overscroll-behavior:contain}#appSelectDialog{overscroll-behavior:contain}#appLockBiometric{display:none!important}</style>\n'

# The classification image action must share the image, not write it to Gallery.
old_class_share = "if(saveOnly){await saveImageToGallery(blob,'gozaresh-daste.png');return}const file=new File([blob],'gozaresh-daste.png',{type:'image/png'});"
new_class_share = "if(saveOnly){await saveImageToGallery(blob,'gozaresh-daste.png');return}if(window.AndroidBridge&&typeof window.AndroidBridge.shareImageBase64==='function'){const bytes=new Uint8Array(await blob.arrayBuffer());let binary='';for(let i=0;i<bytes.length;i+=0x8000)binary+=String.fromCharCode(...bytes.subarray(i,i+0x8000));window.AndroidBridge.shareImageBase64(btoa(binary),'gozaresh-daste.png');return}const file=new File([blob],'gozaresh-daste.png',{type:'image/png'});"
if old_class_share in html:
    replace_once(old_class_share,new_class_share,"classification image sharing")


required = [
    "window.AndroidBridge.copyText(txt)",
    "window.AndroidBridge.saveImageToGalleryBase64(btoa(binary),name)",
    "window.AndroidBridge.saveTextFile('backup-hesab-ab.json'",
]
for marker in required:
    if marker not in html:
        raise SystemExit(f"Required Android integration is missing: {marker}")


# Keep the original v12 custom dropdown implementation as the only renderer.
# The app-select-popup layer is intentionally not injected: it wrapped selects a
# second time and caused two stacked controls in the service form.
if 'id="app-select-popup-script"' in html:
    raise SystemExit("Duplicate app-select popup layer unexpectedly exists in source.")

# Closed-app background sync (v83): expose the notice/reminder renderers so a
# restored snapshot can refresh them, then inject the Android queue bridge.
# The pattern-lock key is deliberately never read by the injected snapshot.
notice_anchor = "window.noticeSetType=function(t,el)"
if html.count(notice_anchor) != 1:
    raise SystemExit("Notice renderer anchor changed; refusing an unsafe background-sync patch.")
html = html.replace(
    notice_anchor,
    "window.__farshadRenderNotices=render;\n  " + notice_anchor,
    1,
)
reminder_anchor = "window.remAdd=function()"
if html.count(reminder_anchor) != 1:
    raise SystemExit("Reminder renderer anchor changed; refusing an unsafe background-sync patch.")
html = html.replace(
    reminder_anchor,
    "window.__farshadRenderReminders=function(){render();schedule();};\n  " + reminder_anchor,
    1,
)

background_sync_js = Path("scripts/background-sync-injection.js").read_text(encoding="utf-8")
if "</script" in background_sync_js.lower():
    raise SystemExit("Background-sync injection must not contain a closing script tag.")
background_sync_block = (
    '\n<script id="farshad-background-sync-v83">\n'
    + background_sync_js
    + "\n</script>\n"
)
if 'id="farshad-background-sync-v83"' not in html:
    if "</body>" in html:
        # v83 contains earlier closing tags from appended layers; the bridge
        # must run after every app script, so insert before the last one.
        head, tail = html.rsplit("</body>", 1)
        html = head + background_sync_block + "</body>" + tail
    else:
        html += background_sync_block

for marker in [
    'id="farshad-background-sync-v83"',
    "bridge.queueBackgroundSync(payloadJson, JSON.stringify(meta))",
    "snapshot.notices = extras.notices",
    "snapshot.reminders = extras.reminders",
    "snapshot.settings = extras.settings",
]:
    if marker not in html:
        raise SystemExit(f"Background-sync injection is missing: {marker}")
if "farshad_app_pattern_hash_v1" in background_sync_js:
    raise SystemExit("Pattern lock must not be included in background sync.")

path.write_text(html, encoding="utf-8")

# Build compatibility: optional presentation patches are maintained separately.

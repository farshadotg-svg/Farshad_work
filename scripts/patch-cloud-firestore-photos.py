from pathlib import Path
import re

path = Path('index.html')
html = path.read_text(encoding='utf-8')

upload_start = 'async function cloudUploadSnapshot(uid,expectedGeneration=null){'
download_start = 'async function cloudDownloadSnapshot(uid,docData){'
legacy_start = '// سازگاری با نسخه‌های قدیمی که فقط سه مجموعه داده را در سند اصلی نگه می‌داشتند.'

if html.count(upload_start) != 1 or html.count(download_start) != 1 or html.count(legacy_start) != 1:
    raise SystemExit('Cloud backup function anchors changed; refusing an unsafe patch.')

start = html.index(upload_start)
download = html.index(download_start, start)
legacy = html.index(legacy_start, download)

new_upload = r'''async function cloudUploadSnapshot(uid,expectedGeneration=null){
 const photoItems=await invoicePhotoGetAll();
 const photoChars=photoItems.reduce((sum,photo)=>sum+(typeof photo.dataUrl==='string'?photo.dataUrl.length:0),0);
 // Firestore-only photo backup: keep each chunk far below Firestore's 1 MiB document limit.
 // The total cap prevents unexpectedly large uploads and keeps usage predictable on the free tier.
 if(photoChars>12*1024*1024)throw new Error('حجم مجموع عکس‌ها برای پشتیبان‌گیری ابری بیش از ۱۲ مگابایت است. تعداد عکس‌ها را کمتر کن یا از فایل پشتیبان استفاده کن.');
 const base=fbDb.collection('users').doc(uid);
 const previous=await base.get();
 const oldGeneration=previous.exists&&previous.data().backupManifest?previous.data().backupManifest.generation:null;
 if((oldGeneration||null)!==(expectedGeneration||null))throw new Error('نسخه پشتیبان ابری در دستگاه دیگری تغییر کرده است؛ برای جلوگیری از بازنویسی اطلاعات، همگام‌سازی متوقف شد.');
 const generation=String(Date.now())+'-'+Math.random().toString(36).slice(2,8);
 const col=base.collection('backupChunks');
 const photos=photoItems.map(photo=>({id:String(photo.id),serviceId:String(photo.serviceId||photo.id),dataUrl:photo.dataUrl}));
 let chunks=[];
 try{
  const payload={schemaVersion:4,snapshot:cloudLocalSnapshot(),invoicePhotos:photos};
  chunks=cloudSplitText(JSON.stringify(payload));
  for(let i=0;i<chunks.length;i+=450){
   const batch=fbDb.batch();
   chunks.slice(i,i+450).forEach((data,j)=>batch.set(col.doc(generation+'-'+(i+j)),{generation:generation,index:i+j,total:chunks.length,data:data}));
   await batch.commit();
  }
  await fbDb.runTransaction(async transaction=>{
   const current=await transaction.get(base);
   const currentGeneration=current.exists&&current.data().backupManifest?current.data().backupManifest.generation:null;
   if((currentGeneration||null)!==(oldGeneration||null))throw new Error('همگام‌سازی هم‌زمان از دستگاه دیگری انجام شده است؛ اطلاعات جدید برای جلوگیری از حذف داده‌ها جایگزین نشد.');
   transaction.set(base,{
    backupManifest:{generation:generation,total:chunks.length,schemaVersion:4,photoCount:photos.length,photoChars:photoChars,createdAt:firebase.firestore.FieldValue.serverTimestamp()},
    updatedAt:firebase.firestore.FieldValue.serverTimestamp(),schemaVersion:4
   },{merge:true});
  });
 }catch(uploadError){
  try{
   const created=await col.where('generation','==',generation).get();
   for(let i=0;i<created.docs.length;i+=450){
    const batch=fbDb.batch();created.docs.slice(i,i+450).forEach(d=>batch.delete(d.ref));await batch.commit();
   }
  }catch(cleanChunkError){}
  throw uploadError;
 }
 /* The new manifest is committed. Old data can now be cleaned safely. */
 if(oldGeneration&&oldGeneration!==generation){
  try{
   const old=await col.where('generation','==',oldGeneration).get();
   let oldPhotoRefs=[];
   try{
    const oldParts=old.docs.map(d=>d.data()).sort((a,b)=>a.index-b.index);
    if(oldParts.length&&oldParts.every((part,i)=>part.index===i&&typeof part.data==='string')){
     const oldPayload=JSON.parse(oldParts.map(part=>part.data).join(''));
     // Clean up photos from legacy schema v3 only. New schema v4 stores photos in Firestore chunks.
     if(oldPayload.schemaVersion===3)oldPhotoRefs=Array.isArray(oldPayload.invoicePhotos)?oldPayload.invoicePhotos.filter(x=>x&&x.path).map(x=>x.path):[];
    }
   }catch(parseOldError){}
   for(let i=0;i<old.docs.length;i+=450){
    const batch=fbDb.batch();old.docs.slice(i,i+450).forEach(d=>batch.delete(d.ref));await batch.commit();
   }
   if(fbStorage)for(const photoPath of oldPhotoRefs){try{await fbStorage.ref(photoPath).delete()}catch(cleanPhotoError){}}
  }catch(cleanError){/* Retaining old backup data is safer than risking the active generation. */}
 }
 return {generation,total:chunks.length,photos:photos.length};
}
'''

new_download = r'''async function cloudDownloadSnapshot(uid,docData){if(docData.backupManifest&&docData.backupManifest.generation){const m=docData.backupManifest;const snap=await fbDb.collection('users').doc(uid).collection('backupChunks').where('generation','==',m.generation).get();const parts=snap.docs.map(d=>d.data()).sort((a,b)=>a.index-b.index);if(parts.length!==m.total||parts.some((p,i)=>p.index!==i||typeof p.data!=='string'))throw new Error('نسخه پشتیبان ابری ناقص است؛ اطلاعات گوشی دست‌نخورده ماند.');const payload=JSON.parse(parts.map(p=>p.data).join(''));if(!payload||!payload.snapshot)throw new Error('ساختار پشتیبان ابری معتبر نیست.');if(payload.schemaVersion===4){const photos=Array.isArray(payload.invoicePhotos)?payload.invoicePhotos:[];if(photos.some(item=>!item||item.id==null||!invoicePhotoValid(item.dataUrl)))throw new Error('یکی از عکس‌های پشتیبان ابری معتبر نیست.');payload.snapshot.invoicePhotos=photos.map(item=>({id:String(item.id),serviceId:String(item.serviceId||item.id),dataUrl:item.dataUrl}));return payload.snapshot}if(payload.schemaVersion===3){if((payload.invoicePhotos||[]).length&&!fbStorage)throw new Error('این نسخه قدیمی عکس‌ها را در Firebase Storage نگه می‌دارد و Storage این پروژه فعال نیست.');const photos=[];for(const item of (payload.invoicePhotos||[])){if(!item||!item.path||item.id==null)throw new Error('مشخصات یکی از عکس‌های پشتیبان قدیمی نامعتبر است.');const bytes=await fbStorage.ref(item.path).getBytes(5000000);const dataUrl=await cloudReadAsDataUrl(bytes,item.mime||'image/jpeg');if(!invoicePhotoValid(dataUrl))throw new Error('یکی از عکس‌های ابری معتبر نیست.');photos.push({id:String(item.id),serviceId:String(item.serviceId||item.id),dataUrl:dataUrl})}payload.snapshot.invoicePhotos=photos;return payload.snapshot}throw new Error('نسخه پشتیبان ابری با این نسخه برنامه سازگار نیست.');}
'''

html = html[:start] + new_upload + new_download + html[legacy:]
html = html.replace('Google Sign-in، Firestore، Storage و قوانین دسترسی Firebase باید فعال باشند.', 'Google Sign-in، Firestore و قوانین دسترسی Firebase باید فعال باشند.')
if 'schemaVersion:4' not in html or 'payload.schemaVersion===4' not in html:
    raise SystemExit('Firestore photo backup patch verification failed.')
path.write_text(html, encoding='utf-8')
print('Firestore-only photo backup patch applied.')

# Build pipeline trigger: validate and apply the Firestore-only photo backup patch.

/* Ponte web: substitui o AndroidApp nativo no navegador (PWA). */
(function(){
var BASE='https://dwqhhhrsfnjnpbzlzabk.supabase.co';
var KEY='eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImR3cWhoaHJzZm5qbnBiemx6YWJrIiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTY0MTU4NjMsImV4cCI6MjExMTk5MTg2M30.t3F7yt97GbkI8_3cZTF-d8Zl71vVu8aSpaMytGgOjYg';
var OK=/^\/rest\/v1\/(avisos|projetos|materiais|materiais_setor|conjuntos_setor|carros_setor|pc_envios)(\?.*)?$|^\/rest\/v1\/rpc\/(carro_salvar|carro_remover|conj_salvar|conj_remover|conta_criar|conta_entrar|conta_redefinir|conta_trocar_senha|set_imp_pc|del_pc|del_projeto|ren_projeto|edit_projeto|reg_membro|list_lideres|edit_material_id|del_material_id|upd_material_setor|list_membros|pc_status|pc_pedir|pc_sessao|pc_encerrar|pc_texto_enviar|setor_listar|setor_salvar|ia_analisar|ia_confirmar|ia_decidir|ia_regra_ativar|ia_regra_salvar|ia_sync|set_rem_ms|set_rem|upd_aviso|set_ok)$/;
function allowed(p){return !(p.indexOf('..')>=0||p.indexOf('\\')>=0||p.indexOf('#')>=0)&&OK.test(p)}
function done(id,s,t){try{window.__netDone(id,s,t)}catch(e){}}
/* ---- OCR (Tesseract.js, carregado so quando precisa) ---- */
var tw=null,twP=null;
function loadScript(src){return new Promise(function(ok,no){var s=document.createElement('script');s.src=src;s.onload=ok;s.onerror=no;document.head.appendChild(s)})}
function worker(){if(twP)return twP;twP=loadScript('ocr/tesseract.min.js').then(function(){
 var simd=true;try{simd=WebAssembly.validate(new Uint8Array([0,97,115,109,1,0,0,0,1,5,1,96,0,1,123,3,2,1,0,10,10,1,8,0,65,0,253,15,253,98,11]))}catch(e){simd=false}
 return Tesseract.createWorker('por',1,{workerPath:'ocr/worker.min.js',corePath:'ocr/'+(simd?'tesseract-core-simd-lstm.wasm.js':'tesseract-core-lstm.wasm.js'),langPath:'ocr/',gzip:true,cacheMethod:'write'})}).then(function(w){tw=w;return w});twP['catch'](function(){twP=null});return twP}
function reco(b64){return worker().then(function(w){return w.recognize('data:image/jpeg;base64,'+b64)}).then(function(r){return (r&&r.data&&r.data.text)||''})}
var perm=function(){try{return typeof Notification!=='undefined'&&Notification.permission==='granted'}catch(e){return false}};
window.AndroidApp={
 net:function(id,method,path,body){
  if(!allowed(path)||(method!=='GET'&&method!=='POST')){done(id,0,'');return}
  var h={'apikey':KEY,'Authorization':'Bearer '+KEY,'Content-Type':'application/json','Prefer':'return=minimal'};
  var o={method:method,headers:h};if(method==='POST'&&body)o.body=body;
  fetch(BASE+path,o).then(function(r){return r.text().then(function(t){done(id,r.status,t)})},function(){done(id,0,'')})},
 scan:function(b64){reco(b64).then(function(t){try{window.__scanDone(true,t)}catch(e){}},function(){try{window.__scanDone(false,'')}catch(e){}})},
 ocr:function(id,b64){reco(b64).then(function(t){try{window.__ocrDone&&window.__ocrDone(id,true,t)}catch(e){}},function(){try{window.__ocrDone&&window.__ocrDone(id,false,'')}catch(e){}})},
 appInfo:function(){return JSON.stringify({v:'PWA '+(window.S343_PWA_VER||'1.0'),code:(window.S343_PWA_CODE||1),sdk:0,notif:perm(),bat:true,inst:true})},
 askNotif:function(){try{Notification.requestPermission()}catch(e){}},
 openSettings:function(){},
 setRole:function(role,name){try{localStorage.setItem('s343pwa_role',JSON.stringify({role:role,name:name}))}catch(e){}}
};
if('serviceWorker' in navigator)window.addEventListener('load',function(){navigator.serviceWorker.register('sw.js',{updateViaCache:'none'}).catch(function(){})});
})();

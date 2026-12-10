(0,eval)(await (await fetch('patchjs.js')).text());
window.__waitEv=async function(ev,k,t){let st=Date.now();while(Date.now()-st<(t||30000)){if(__mw.events.slice(k).some(e=>e[1]===ev))return true;await __sleep(200);}return false};
window.__go=async function(){const k=__mw.events.length;__mwNav('ok');await __waitEv('screenReady',k,25000);await __sleep(1500);return __mwPatch.scene};
window.__step=async function(name){
 if(name==='title'){await __waitEv('screenReady',0,20000);await __sleep(2000);}
 else if(name==='levels'){await __go();await __go();}
 else if(name==='levelintro'){const k=__mw.events.length;__mwNav('ok');await __waitEv('levelReady',k);await __sleep(1500);}
 else if(name==='game'){__mwNav('ok');await __sleep(6000);}
 else if(name==='help'){__p.mwHelp();await __sleep(2500);}
 else if(name==='win'){__mwNav('ok');await __sleep(2000);__p.mwWin();await __sleep(5000);}
 return __mwPatch.scene+' '+innerWidth+'x'+innerHeight};
'ok'

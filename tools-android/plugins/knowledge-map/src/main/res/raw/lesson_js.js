/* Runs after the page's own engine. A finger on a drawing that cannot be dragged should still scroll the page. */
(function(){
  try{var t=(typeof TOPICS!=='undefined'&&TOPICS[window.PAGE])||{},c=document.getElementById('cv');
    if(c&&!t.drag)c.style.touchAction='pan-y';}catch(e){}
  /* Previous / next: tells the app to turn the page instead of opening one on top. */
  var turn={};document.querySelectorAll('.pager a').forEach(function(a){a.href+='&turn=1';turn[a.classList.contains('nx')?'nx':'pv']=a});
  /* The page's keys for its own (hidden) bars, on a hardware keyboard: [ ] turn pages, / searches. */
  addEventListener('keydown',function(e){
    if(e.metaKey||e.ctrlKey||e.altKey||/input|select|textarea/i.test(e.target.tagName||'')&&e.target.type!=='range')return;
    var next=e.key===']'||e.key==='PageDown',back=e.key==='['||e.key==='PageUp';
    if(e.key!=='/'&&!next&&!back)return;
    e.preventDefault();e.stopImmediatePropagation();
    if(e.key==='/')location.href='/search';else{var a=next?turn.nx:turn.pv;if(a)a.click()}
  },true);
})();

/* Runs after the page's own engine. A finger on a drawing that cannot be dragged should still scroll the page. */
(function(){
  try{var t=(typeof TOPICS!=='undefined'&&TOPICS[window.PAGE])||{},c=document.getElementById('cv');
    if(c&&!t.drag)c.style.touchAction='pan-y';}catch(e){}
})();

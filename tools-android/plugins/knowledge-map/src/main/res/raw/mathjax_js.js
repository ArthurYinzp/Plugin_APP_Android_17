/* Stands in for the MathJax download: renders \( \) and \[ \] with the KaTeX copy inside the atlas, offline. */
(function(){
  var re=/\\\(([\s\S]+?)\\\)|\\\[([\s\S]+?)\\\]/g;
  function typeset(root){
    var w=document.createTreeWalker(root,NodeFilter.SHOW_TEXT),n,list=[];
    while((n=w.nextNode()))if(/\\[(\[]/.test(n.data)&&!/^(SCRIPT|STYLE|TEXTAREA)$/.test(n.parentNode.nodeName))list.push(n);
    list.forEach(function(n){
      var f=document.createDocumentFragment(),i=0,m;re.lastIndex=0;
      while((m=re.exec(n.data))){
        f.appendChild(document.createTextNode(n.data.slice(i,m.index)));
        var s=document.createElement('span');katex.render(m[1]||m[2],s,{displayMode:!m[1],throwOnError:false,strict:false});
        f.appendChild(s);i=re.lastIndex}
      f.appendChild(document.createTextNode(n.data.slice(i)));n.parentNode.replaceChild(f,n)})}
  var l=document.createElement('link');l.rel='stylesheet';l.href='/_km/katex/katex.min.css';document.head.appendChild(l);
  var s=document.createElement('script');s.src='/_km/katex/katex.min.js';
  s.onload=function(){
    window.MathJax={typesetPromise:function(els){try{(els||[document.body]).forEach(typeset);return Promise.resolve()}catch(e){return Promise.reject(e)}}};
    var go=function(){typeset(document.body)};
    if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',go);else go()};
  document.head.appendChild(s);
})();

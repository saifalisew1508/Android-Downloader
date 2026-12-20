// In-memory, local extractive preview for the active document.
if (window === window.top) {
  let previous = "";
  function highlights() {
    const root = document.querySelector("article,main") || document;
    const lines = Array.from(root.querySelectorAll("p")).slice(0,80)
      .filter(p => p.getClientRects().length && !p.closest("form,nav,footer,aside,[contenteditable]"))
      .map(p => p.innerText.trim()).filter(t => t.length > 65);
    const text = lines.join(" ").slice(0,16000);
    const sentences = text.match(/[^.!?।]+[.!?।]+/gu) || lines;
    const words = s => s.toLowerCase().match(/[\p{L}\p{M}]{4,}/gu) || [];
    const counts = new Map();
    for (const w of words(text)) counts.set(w,(counts.get(w)||0)+1);
    const result = sentences.slice(0,120).map((s,i) => {
      const terms = words(s);
      return {s:s.trim(),i,score:terms.reduce((sum,w)=>sum+(counts.get(w)||0),0)/(terms.length+4)};
    }).filter(o=>o.s.length>35 && o.s.length<450).sort((a,b)=>b.score-a.score)
      .slice(0,3).sort((a,b)=>a.i-b.i).map(o=>o.s).join("\n\n");
    if(result!==previous){
      previous=result;
      browser.runtime.sendNativeMessage("downloader",{highlights:result}).catch(()=>{});
    }
  }
  setTimeout(highlights,900);
  addEventListener("pageshow",highlights);
  addEventListener("popstate",()=>setTimeout(highlights,900));
}

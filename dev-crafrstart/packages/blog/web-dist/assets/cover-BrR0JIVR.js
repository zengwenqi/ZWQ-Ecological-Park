const s=["#f6f4f0","#fbfaf7","#efede7"];function l(e){return e.replace(/&/g,"&amp;").replace(/</g,"&lt;").replace(/>/g,"&gt;").replace(/"/g,"&quot;").replace(/'/g,"&apos;")}function p(e,t){const o=[...e.trim()];if(!o.length)return["未命名"];const n=[o.slice(0,t).join("")];if(o.length>t){const i=o.slice(t,t*2);n.push(i.length===o.length-t?i.join(""):`${i.join("")}…`)}return n}function x(e,t="小站 · 文字封面"){const o=(e||"未命名").trim(),n=p(o,10),i=[...o][0]??"文",f=t.trim(),r=n.map((c,g)=>`<text x="96" y="${330+g*86}" font-family="'Noto Serif SC','Songti SC',serif" font-size="72" font-weight="600" fill="#161616">${l(c)}</text>`).join(""),a=`<svg xmlns="http://www.w3.org/2000/svg" width="1200" height="750" viewBox="0 0 1200 750" role="img">
  <defs>
    <linearGradient id="paper" x1="0" y1="0" x2="1" y2="1">
      <stop offset="0" stop-color="${s[0]}"/>
      <stop offset="0.55" stop-color="${s[1]}"/>
      <stop offset="1" stop-color="${s[2]}"/>
    </linearGradient>
  </defs>
  <rect width="1200" height="750" fill="url(#paper)"/>
  <text x="1010" y="700" text-anchor="middle" font-family="'Noto Serif SC','Songti SC',serif" font-size="590" fill="#111111" opacity="0.06">${l(i)}</text>
  <rect x="96" y="122" width="64" height="4" fill="#161616"/>
  <text x="96" y="192" font-family="ui-monospace,Menlo,Consolas,monospace" font-size="18" letter-spacing="6" fill="#9a9a9a">${l(f.toUpperCase())}</text>
  ${r}
  <line x1="96" y1="620" x2="1104" y2="620" stroke="#dcd9d2" stroke-width="1"/>
  <text x="96" y="660" font-family="'Noto Sans SC',sans-serif" font-size="18" letter-spacing="3" fill="#9a9a9a">RECORD · SHARE · LIVE</text>
</svg>`;return`data:image/svg+xml;charset=utf-8,${encodeURIComponent(a)}`}function h(e,t){return e.cover||x(e.title,t)}export{h as c};

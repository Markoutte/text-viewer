package com.markoutte.textviewer;

/** Self-contained JavaScript used to capture and restore WebView reading anchors. */
final class ReloadAnchorScripts {

    private ReloadAnchorScripts() {
    }

    static final String CAPTURE = "(function(){"
            + "function n(s){return String(s==null?'':s).replace(/\\s+/g,' ').trim();}"
            + "function t(s){s=n(s);return s.length>220?s.slice(0,220):s;}"
            + "var sx=window.pageXOffset||document.documentElement.scrollLeft||0;"
            + "var sy=window.pageYOffset||document.documentElement.scrollTop||0;"
            + "var vh=window.innerHeight||document.documentElement.clientHeight||0;"
            + "var dh=Math.max(document.body?document.body.scrollHeight:0,"
            + "document.documentElement.scrollHeight||0);"
            + "var max=Math.max(1,dh-vh);"
            + "var a=[];"
            + "function add(el,k,i){"
            + "var r=el.getBoundingClientRect();"
            + "if(!r||(r.width===0&&r.height===0))return;"
            + "if(r.bottom<-60||r.top>vh+60)return;"
            + "var isImg=el.tagName==='IMG';"
            + "var txt=isImg?n(el.getAttribute('alt')||el.getAttribute('title')||''):"
            + "t(el.textContent||'');"
            + "if(!txt&&k!=='image'&&k!=='diagram')return;"
            + "var alt=isImg?t(el.getAttribute('alt')||el.getAttribute('title')||''):'';"
            + "a.push({kind:k,index:i,id:el.id||'',text:txt,alt:alt,"
            + "top:Math.round(r.top),docTop:Math.round(r.top+sy)});"
            + "}"
            + "var i,x;"
            + "x=document.querySelectorAll('h1,h2,h3,h4,h5,h6');"
            + "for(i=0;i<x.length;i++)add(x[i],'heading',i);"
            + "x=document.querySelectorAll('img');"
            + "for(i=0;i<x.length;i++)add(x[i],'image',i);"
            + "x=document.querySelectorAll('.mermaid');"
            + "for(i=0;i<x.length;i++)add(x[i],'diagram',i);"
            + "x=document.querySelectorAll('table,pre,blockquote,li,p,figure,hr');"
            + "for(i=0;i<x.length;i++)add(x[i],'block',i);"
            + "a.sort(function(p,q){var d1=Math.abs(p.top),d2=Math.abs(q.top);"
            + "if(d1!==d2)return d1-d2;return p.top-q.top;});"
            + "a=a.slice(0,18);"
            + "return JSON.stringify({scrollX:Math.round(sx),scrollY:Math.round(sy),"
            + "ratio:sy/max,docHeight:Math.round(dh),viewportHeight:Math.round(vh),"
            + "anchors:a});"
            + "})()";

    private static String smoothFunction() {
        return "function smoothTo(x,y){"
                + "var dh=Math.max(document.body?document.body.scrollHeight:0,"
                + "document.documentElement.scrollHeight||0);"
                + "var vh=window.innerHeight||document.documentElement.clientHeight||0;"
                + "var max=Math.max(0,dh-vh);"
                + "y=Math.max(0,Math.min(max,y));"
                + "var st=window.__appRestoreScrollState;"
                + "var curY=window.pageYOffset||document.documentElement.scrollTop||0;"
                + "if(st&&st.x===x&&st.targetY===y&&(st.active||Math.abs(curY-y)<=2))return;"
                + "if(st&&st.raf){cancelAnimationFrame(st.raf);}"
                + "if(!window.requestAnimationFrame){window.scrollTo(x,y);"
                + "window.__appRestoreScrollState=null;return;}"
                + "var startY=curY;"
                + "var startX=window.pageXOffset||document.documentElement.scrollLeft||0;"
                + "var dist=Math.abs(y-startY);"
                + "if(dist<2){window.scrollTo(x,y);window.__appRestoreScrollState=null;return;}"
                + "var duration=Math.min(650,Math.max(360,Math.round(320+dist/10)));"
                + "var next={x:x,targetY:y,active:true,raf:0};"
                + "window.__appRestoreScrollState=next;"
                + "var startTime=-1;"
                + "function step(now){"
                + "if(window.__appRestoreScrollState!==next||!next.active)return;"
                + "if(startTime<0)startTime=now;"
                + "var t=Math.min(1,(now-startTime)/duration);"
                + "var e=1-Math.pow(1-t,3);"
                + "window.scrollTo(Math.round(startX+(x-startX)*e),"
                + "Math.round(startY+(y-startY)*e));"
                + "if(t<1){next.raf=requestAnimationFrame(step);}"
                + "else{next.active=false;next.raf=0;}"
                + "}"
                + "next.raf=requestAnimationFrame(step);"
                + "}";
    }

    static String apply(String anchorJson) {
        return applyScript(anchorJson, false);
    }

    static String applySmooth(String anchorJson) {
        return applyScript(anchorJson, true);
    }

    static String smoothScrollTo(int x, int y) {
        return "(function(){try{" + smoothFunction()
                + "smoothTo(" + x + "," + y + ");return true;"
                + "}catch(e){return false;}})()";
    }

    private static String applyScript(String anchorJson, boolean smooth) {
        String setBest = smooth ? "smoothTo(ax,target);" : "window.scrollTo(ax,target);";
        String setFallback = smooth ? "smoothTo(fx,fy);" : "window.scrollTo(fx,fy);";
        return "(function(savedJson){try{"
                + smoothFunction()
                + "var saved=JSON.parse(savedJson);"
                + "var sy=window.pageYOffset||document.documentElement.scrollTop||0;"
                + "var vh=window.innerHeight||document.documentElement.clientHeight||0;"
                + "var dh=Math.max(document.body?document.body.scrollHeight:0,"
                + "document.documentElement.scrollHeight||0);"
                + "var max=Math.max(0,dh-vh);"
                + "function n(s){return String(s==null?'':s).replace(/\\s+/g,' ').trim();}"
                + "function sim(a,b){"
                + "a=n(a);b=n(b);if(!a||!b)return 0;"
                + "if(a===b)return 100;"
                + "if(a.indexOf(b)>=0||b.indexOf(a)>=0)return 85;"
                + "var min=Math.min(a.length,b.length),p=0;"
                + "while(p<min&&a.charAt(p)===b.charAt(p))p++;"
                + "var score=(p/Math.max(1,Math.max(a.length,b.length)))*55;"
                + "var ta=a.split(' '),tb=b.split(' '),i,inter=0;"
                + "var seen={},union={},uc=0;"
                + "for(i=0;i<ta.length;i++)seen['$'+ta[i]]=1;"
                + "for(i=0;i<tb.length;i++){var key='$'+tb[i];"
                + "if(!union[key]){union[key]=1;uc++;if(seen[key])inter++;}}"
                + "for(i=0;i<ta.length;i++){var key2='$'+ta[i];"
                + "if(!union[key2]){union[key2]=1;uc++;}}"
                + "if(uc>0)score=Math.max(score,(inter/uc)*80);"
                + "return score;}"
                + "function candidates(kind){"
                + "if(kind==='heading')return document.querySelectorAll('h1,h2,h3,h4,h5,h6');"
                + "if(kind==='image')return document.querySelectorAll('img');"
                + "if(kind==='diagram')return document.querySelectorAll('.mermaid');"
                + "return document.querySelectorAll('table,pre,blockquote,li,p,figure,hr');}"
                + "var expected=(saved.ratio||0)*max;"
                + "var best=null,bestScore=0;"
                + "var anchors=saved.anchors||[];"
                + "for(var ai=0;ai<anchors.length;ai++){"
                + "var an=anchors[ai];"
                + "var els=candidates(an.kind||'block');"
                + "for(var i=0;i<els.length;i++){"
                + "var el=els[i];"
                + "var r=el.getBoundingClientRect();"
                + "if(!r||(r.width===0&&r.height===0))continue;"
                + "var isImg=(an.kind==='image');"
                + "var txt=isImg?n(el.getAttribute('alt')||el.getAttribute('title')||''):"
                + "n(el.textContent||'');"
                + "var ref=isImg?(an.alt||an.text):an.text;"
                + "var score=sim(ref,txt);"
                + "if(isImg&&!ref&&!txt)score=35;"
                + "if(an.id&&el.id===an.id)score+=60;"
                + "if(isImg){if(i===an.index)score+=18;}"
                + "else if(an.kind==='diagram'){if(i===an.index)score+=35;}"
                + "else if(i===an.index)score+=4;"
                + "if(max>0){"
                + "var dist=Math.abs((r.top+sy)-expected)/max*10;"
                + "score-=Math.min(10,dist);}"
                + "if(score>bestScore){bestScore=score;best={el:el,an:an};}"
                + "}}"
                + "if(best&&bestScore>=25){"
                + "var br=best.el.getBoundingClientRect();"
                + "var target=Math.round(sy+br.top-best.an.top);"
                + "target=Math.max(0,Math.min(max,target));"
                + "var ax=Math.round(saved.scrollX||0);"
                + setBest
                + "return true;}"
                + "var fallback=Math.round(saved.scrollY||0);"
                + "var fx=Math.round(saved.scrollX||0);"
                + "var fy=Math.max(0,Math.min(max,fallback));"
                + setFallback
                + "return false;"
                + "}catch(e){return false;}})(" + org.json.JSONObject.quote(anchorJson) + ")";
    }
}

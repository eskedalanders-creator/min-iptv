import asyncio
exec(open('/tmp/tvl.py').read().split("async def main")[0])
JS=r"""(()=>{const T=Date.parse('2026-12-23T19:00:00Z'),m=60000,mk=(a,b,lg)=>{const ta=teamAl(a),tb=teamAl(b);return {ta,tb,wa:mWeak(a),wb:mWeak(b),toks:[...ta,...tb],sub:a+' '+b+' '+lg,land:LAND_AL.some(g=>g.includes(nrmT(a).trim())),t:T,bad:new Set()}};
const p=(t,s,e,d)=>({t,d:d||'',s:T+s*m,e:T+e*m});const br=mk('Brann','Viking','Eliteserien');
const R=[['riktig kamp',br,p('Eliteserien: Brann - Viking',-15,120),30],['starter tidlig',br,p('Fotball: Brann-Viking',-55,115),30],['lag i omtalen',br,p('Eliteserien direkte',-10,120,'SK Brann møter Viking på Stadion'),30],
['reprise',br,p('Reprise: Brann - Viking',-10,110),-1],['høydepunkter',br,p('Høydepunkter: Brann - Viking',0,60),-1],['reprise i omtalen',br,p('Brann - Viking',-10,110,'Reprise fra søndag'),-1],['feil dag/tid (4 t senere)',br,p('Brann - Viking',240,360),0],['klokka 1 t feil',br,p('Brann - Viking',60,180),14],['studio',br,p('Studio: Brann - Viking',-30,60),18],
['annen kamp samme lag',br,p('Eliteserien: Brann - Molde',-10,110),-1],['annen kamp',br,p('Premier League: Chelsea - Arsenal',-10,110),-1],['kvinnekamp',br,p('Toppserien: Brann - Viking kvinner',-10,110),-1],['bare Brann i tittel',br,p('Fotball: Brann direkte',-10,110),18],['håndball',br,p('Håndball: Kolstad mot Elverum',-10,110),-1],['nyheter',br,p('Nyhetene',-10,110),0],['Brann i nyhetsomtale',br,p('Nyhetene',-10,110,'Stor brann i Oslo'),0],
['landslag norsk navn',mk('Norway','Sweden','Nations League'),p('Nations League: Norge - Sverige',-20,120),30],['TV Norge-felle',mk('Norway','Sweden','Nations League'),p('Norge rundt',-20,120),0],['Man Utd',mk('Manchester United','Tottenham Hotspur','Premier League'),p('Man Utd v Spurs',-10,120),30],['Inter',mk('Internazionale','AS Roma','Serie A'),p('Serie A: Inter - Roma',-10,120),30],['West Brom',mk('West Bromwich Albion','Coventry City','Championship'),p('EFL: West Brom - Coventry',-10,120),30],['Sporting',mk('Sporting CP','Benfica','Primeira Liga'),p('Sporting - Benfica',-10,120),30]];
return R.map(([n,F,x,w])=>{const g=mProof(x,F,T);return (g===w?'ok  ':'FEIL')+' '+n+' → '+g+(g===w?'':' ventet '+w)}).join('\n')})()"""
FIND=r"""(async([title,desc])=>{const T=Date.now()-20*60000;DB.live.forEach(c=>{c._t=0});window.__pl=[];selectLive=c=>{window.__pl.push(c.nm||c.name);current=c};
epgGet=async c=>{const l=[{t:/1/.test(c.name)&&title?title:'Magasin',d:desc,s:T-10*60000,e:T+110*60000}];EPG.set(c.key,{t:Date.now(),list:l});return l};
 setFind('Brann','Viking','Eliteserien',T,'in');await new Promise(r=>setTimeout(r,1500));const a={spilt:[...__pl],bar:$('findBar').innerText.replace(/\n/g,' | '),n:filtered.map(c=>c.nm)};if(document.getElementById('findBad')&&title){document.getElementById('findBad').click();await new Promise(r=>setTimeout(r,300));a.etterFeil=[...__pl]}liveFind=null;return a})"""
async def main():
    async with async_playwright() as p:
        b=await p.chromium.launch();c=await b.new_context(viewport={'width':1280,'height':720});pg=await c.new_page();er=[];pg.on('pageerror',lambda e:er.append(str(e)))
        await pg.route('**/*',lambda r:r.continue_() if r.request.url.startswith(('file:','data:')) else r.abort());await pg.add_init_script(INIT)
        await pg.goto('file:///tmp/tvlt/index.html');await pg.wait_for_timeout(2000);print(await pg.evaluate("c=>__ev(c)",JS))
        await pg.evaluate("""c=>__ev(c)""","""(async()=>{const live=['NO: V Sport 1','NO: V Sport 2','NO: TV 2 Sport 1','NO: TV 2 Sport 2','NO: NRK1','NO: TV 2 Direkte'].map((n,i)=>[i+1,n,'','NO | Norge']);await dbPut({id:'s1',name:'T',url:'http://x/get.php',xt:{host:'http://x',user:'u',pass:'p'},profile:'*',data:{live,vod:[],ser:[]},updated:Date.now(),upgraded:1});await loadSources()})()""")
        for n,a in(('bekreftet','Eliteserien: Brann - Viking'),('ikke i guiden','')):
            print(n,await pg.evaluate("([c,a])=>__ev(c)(a)",[FIND,[a,'']]))
        print('feil',er[:4]);await b.close()
asyncio.run(main())

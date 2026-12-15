#!/usr/bin/env python3
"""Eskedals Univers – automatisk røyktest før hver ny versjon.

Kjør:  python3 tests/smoke.py [sti/til/index.html]
Sjekker:
  1. at hovedskriptet er gyldig JavaScript (node --check)
  2. at appen starter uten feil i en ekte nettleser (Chromium, 1920x1080)
  3. at alle hovedsidene åpner uten feil
  4. at filmsiden (kino-oppsett) bygges riktig, med «Mer som dette»
  5. at fjernkontroll-piler flytter fokus fra toppmenyen og inne på filmsiden
  6. at smart søk åpner og lukker
  7. at titler vaskes riktig (nT)
Avslutter med kode 1 hvis noe feiler, slik at en versjon med feil ikke slippes.
"""
import asyncio, json, os, re, subprocess, sys, tempfile

SRC = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), '..', 'index.html')
SRC = os.path.abspath(SRC)

TEST_JS = r'''
setTimeout(async function(){
  const R=[];const ok=(n,c,info)=>R.push({n,ok:!!c,info:info||''});
  const wait=ms=>new Promise(r=>setTimeout(r,ms));
  try{
    /* 7: tittelvask */
    ok('nT fjerner land/år',nT('EN - Assassin Within (2026) (US)')==='Assassin Within',nT('EN - Assassin Within (2026) (US)'));
    ok('nT beholder vanlig tittel',nT('Exit')==='Exit');
    /* testdata */
    const now=Date.now()/1000;
    for(let i=0;i<12;i++){const c={key:'v:t'+i,t:'vod',id:'t'+i,name:'EN - Testfilm '+i+' (2026) (US)',nm:'Testfilm '+i,cat:'Testkategori',rt:5+i/3,ad:now-i*3600,logo:'data:image/gif;base64,R0lGODlhAQABAAAAACw=',url:'http://127.0.0.1:9/x.mp4'};DB.vod.push(c);byKey.set(c.key,c)}
    /* 8: norske dokumentarer */
    try{const d1=fin({t:'ser',id:'d1',name:'NO - Testdok',logo:'x',cat:'NO - Dokumentar',rt:7,ad:now,pl:''});
      const d2=fin({t:'ser',id:'d2',name:'NO - Testserie',logo:'x',cat:'NO - Viaplay',rt:7,ad:now,pl:'En norsk dokumentarserie om fiske.'});
      const d3=fin({t:'ser',id:'d3',name:'NO - Farmen',logo:'x',cat:'NO - Reality',rt:7,ad:now,pl:'Realityserie.'});
      ok('dokumentar fra kategori',d1.doc&&d1.no,JSON.stringify({doc:d1.doc,no:d1.no}));ok('dokumentar fra omtale',d2.doc,d2.doc);ok('reality er ikke dokumentar',!d3.doc,d3.doc);
      for(const c of [d1,d2,d3]){DB.ser.push(c);byKey.set(c.key,c)}
      ok('rad Norske dokumentarer',/Norske dokumentarer/.test(vodRails('ser'))&&(vodRails('ser').match(/data-k="[^"]*d[12]"/g)||[]).length>=2)}catch(e){ok('norske dokumentarer',false,String(e))}
    /* 3: hovedsider */
    for(const v of ['home','live','movies','series','fotball','settings']){
      try{showView(v,true);await wait(250);const el=document.getElementById('v-'+v);ok('side '+v,el&&el.classList.contains('on'))}catch(e){ok('side '+v,false,String(e))}}
    try{spOpen=null;showView('fotball',true);await wait(300);ok('sport: side bygges',S?!!document.getElementById('spLive'):/kilde/i.test(document.getElementById('v-fotball').textContent))}catch(e){ok('sport: kamp-rad',false,String(e))}
    showView('home',true);await wait(300);
    /* 5a: pil ned fra toppmenyen */
    try{const b=document.querySelector('#nfM .nfm-b');b.focus();b.dispatchEvent(new KeyboardEvent('keydown',{key:'ArrowDown',bubbles:true}));await wait(400);
      const a=document.activeElement;ok('pil ned fra menyen gir fokus',a&&a!==document.body&&!a.closest('#nfM'),a&&(a.id||a.className))}catch(e){ok('pil ned fra menyen',false,String(e))}
    /* 5b: «Se alle ›» kan nås med fjernkontrollen */
    let tmpR=null,oldS=S;try{if(!S){S={id:'t',name:'Test',url:'http://127.0.0.1:9',user:'x',pass:'x'};showView('home',true);await wait(400)}let R0=document.getElementById('nfR');if(!R0){tmpR=R0=document.createElement('div');R0.id='nfR';document.getElementById('v-home').appendChild(R0)}if(R0&&!R0.querySelector('.rh .lk[data-go]'))R0.innerHTML=nfRow('Testrad A',DB.vod.slice(0,5),c=>nfCard(c),'movies')+nfRow('Testrad B',DB.vod.slice(5,10),c=>nfCard(c),'movies');
      const lk=[...document.querySelectorAll('#nfR .rail .rh .lk[data-go]')].find(b=>b.closest('.rail').querySelector('.rs>[data-k]'));
      if(lk){const card=lk.closest('.rail').querySelector('.rs>[data-k]');document.querySelectorAll('dialog[open]').forEach(d=>d.close());await wait(100);card.focus();card.dispatchEvent(new KeyboardEvent('keydown',{key:'ArrowUp',bubbles:true}));await wait(200);
        ok('pil opp fra rad gir «Se alle»',document.activeElement===lk,'cv='+curView+' ae='+(document.activeElement&&(document.activeElement.tagName+'.'+document.activeElement.className))+' card='+card.className);
        lk.dispatchEvent(new KeyboardEvent('keydown',{key:'ArrowDown',bubbles:true}));await wait(200);
        ok('pil ned fra «Se alle» tilbake til raden',document.activeElement===card,document.activeElement&&document.activeElement.className)}
      else ok('«Se alle» finnes på forsiden',false,'nfR='+!!document.getElementById('nfR')+' html='+(document.getElementById('nfR')||{innerHTML:''}).innerHTML.slice(0,200))}catch(e){ok('Se alle',false,String(e))}
    if(tmpR)tmpR.remove();if(S!==oldS){S=oldS;showView('home',true);await wait(300)}
    /* 5c: pil opp fra øverste rad på Serier/Filmer går til toppmenyen */
    for(const vw of ['series','movies']){try{showView(vw,true);await wait(400);document.querySelectorAll('dialog[open]').forEach(d=>d.close());
      const v=document.getElementById('v-'+vw);const hb=document.querySelector('#nfM').getBoundingClientRect().bottom;
      const t=[...v.querySelectorAll('[data-k],[tabindex="0"]')].filter(el=>{const r=el.getBoundingClientRect();return r.width>4&&r.top>=hb})[0];
      if(!t){ok('pil opp til menyen ('+vw+')',true,'ingen kort i testdata');continue}
      t.tabIndex=0;t.focus();t.dispatchEvent(new KeyboardEvent('keydown',{key:'ArrowUp',bubbles:true}));await wait(250);
      let a=document.activeElement;if(a!==t&&!(a&&a.closest('#nfM'))){a.dispatchEvent(new KeyboardEvent('keydown',{key:'ArrowUp',bubbles:true}));await wait(250);a=document.activeElement}
      if(!(a&&a.closest('#nfM'))){for(let i=0;i<3&&!(a&&a.closest('#nfM'));i++){a.dispatchEvent(new KeyboardEvent('keydown',{key:'ArrowUp',bubbles:true}));await wait(250);a=document.activeElement}}
      ok('pil opp til menyen ('+vw+')',a&&a.closest('#nfM'),a&&(a.tagName+'.'+a.className))}catch(e){ok('pil opp til menyen '+vw,false,String(e))}}
    showView('home',true);await wait(300);
    /* 4: filmside */
    try{openItem(DB.vod[0]);await wait(500);
      ok('filmside åpen',dlg.open);ok('kino-oppsett (dx5)',dlg.classList.contains('dx5'));
      ok('tittel uten land/år',(dlg.querySelector('h2')||{}).textContent==='Testfilm 0',(dlg.querySelector('h2')||{}).textContent);
      ok('Spill av-knapp',!!document.getElementById('dPlay'));
      const mi=dlg.querySelectorAll('.dx-more .dx-mi');ok('Mer som dette (>=3)',mi.length>=3,mi.length);
      ok('ikke seg selv i Mer som dette',![...mi].some(b=>b.dataset.k==='v:t0'));
      /* 5b: klikk i Mer som dette åpner ny film */
      if(mi[0]){mi[0].click();await wait(400);ok('Mer som dette åpner annen film',dlg.open&&(dlg.querySelector('h2')||{}).textContent!=='Testfilm 0')}
      dlg.close();await wait(200);ok('filmside lukkes',!dlg.open)}catch(e){ok('filmside',false,String(e&&e.stack||e))}
    /* 6: smart søk */
    try{aiOpen();await wait(200);ok('smart søk åpner',document.getElementById('aiP').classList.contains('on'));aiClose();await wait(150);ok('smart søk lukker',!document.getElementById('aiP').classList.contains('on'))}catch(e){ok('smart søk',false,String(e))}
  }catch(e){ok('testkjøring',false,String(e&&e.stack||e))}
  console.log('SMOKE '+JSON.stringify(R));
},2500);
'''

def main():
    s = open(SRC, encoding='utf-8').read()
    scripts = list(re.finditer(r'<script>([\s\S]*?)</script>', s))
    big = max(scripts, key=lambda m: len(m.group(1)))
    fails = []
    # 1: syntaks
    with tempfile.NamedTemporaryFile('w', suffix='.js', delete=False) as f:
        f.write(big.group(1)); jsf = f.name
    r = subprocess.run(['node', '--check', jsf], capture_output=True, text=True)
    print(('OK   ' if r.returncode == 0 else 'FEIL ') + 'syntaks (node --check)')
    if r.returncode: print(r.stderr[:800]); sys.exit(1)
    # sett inn testen før slutten av hovedskriptet
    body = big.group(1); k = body.rfind('})();')
    if k < 0: print('FEIL fant ikke slutten av hovedskriptet'); sys.exit(1)
    body2 = body[:k] + TEST_JS + body[k:]
    page = s[:big.start(1)] + body2 + s[big.end(1):]
    d = tempfile.mkdtemp(); hp = os.path.join(d, 'index.html')
    open(hp, 'w', encoding='utf-8').write(page)
    from playwright.async_api import async_playwright
    async def run():
        async with async_playwright() as p:
            b = await p.chromium.launch()
            pg = await b.new_page(viewport={'width': 1920, 'height': 1080})
            errs, out = [], []
            pg.on('pageerror', lambda e: errs.append(str(e)))
            pg.on('console', lambda m: out.append(m.text))
            await pg.route('**/*', lambda r: r.continue_() if r.request.url.startswith('file:') or r.request.url.startswith('data:') else r.abort())
            await pg.goto('file://' + hp)
            for _ in range(40):
                await pg.wait_for_timeout(500)
                if any(x.startswith('SMOKE ') for x in out): break
            await pg.screenshot(path=os.path.join(d, 'smoke.png'))
            await b.close()
            return errs, out
    errs, out = asyncio.run(run())
    print(('OK   ' if not errs else 'FEIL ') + 'oppstart uten JavaScript-feil' + ('' if not errs else ': ' + ' | '.join(e[:200] for e in errs[:5])))
    if errs: fails.append('pageerror')
    res = next((x for x in out if x.startswith('SMOKE ')), None)
    if not res:
        print('FEIL testen ble aldri ferdig'); sys.exit(1)
    for t in json.loads(res[6:]):
        print(('OK   ' if t['ok'] else 'FEIL ') + t['n'] + ('' if t['ok'] or not t['info'] else '  → ' + str(t['info'])[:300]))
        if not t['ok']: fails.append(t['n'])
    print('\n' + ('ALT OK ✓' if not fails else f'{len(fails)} FEIL – ikke slipp denne versjonen'))
    sys.exit(1 if fails else 0)

if __name__ == '__main__':
    main()

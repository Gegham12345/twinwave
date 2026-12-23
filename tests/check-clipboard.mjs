// Exercise the exact receiver code offline, including the fallback for denied clipboard access.
import { strict as assert } from 'node:assert'
import { readFileSync } from 'node:fs'
import { runInNewContext } from 'node:vm'

const html = readFileSync(new URL('../android/app/src/main/assets/exchange.html',import.meta.url),'utf8')
const js = html.slice(html.indexOf('function webLink('), html.indexOf('async function media('))
assert(js.includes('async function showText'))
const sample = '  Բարև 🌊\r\nПривіт!\tСәлем!\n<img src=x> & "hello"  '
for (const mode of ['granted','denied','unavailable']) {
    const nodes = {}
    const el = id => nodes[id] ??= {hidden:true}
    const writes = [], receipts = []
    let selected
    const context = {
        URL, el, write: (node,key)=>{ node.textContent=key },
        active:true, timer:0, clearInterval(){}, echo(){}, message(){},
        signal:async(kind,ok)=>receipts.push([kind,ok]),
        navigator: mode==='unavailable' ? {} : {clipboard:{async writeText(text){
            if (mode==='denied') throw Error('denied')
            writes.push(text)
        }}},
        document:{ createRange:()=>({ selectNodeContents(node){selected=node.textContent} }) },
        window:{ getSelection:()=>({removeAllRanges(){},addRange(){}}) }
    }
    runInNewContext(js,context)
    for (const invalid of [null,{},'', '  ', 'a\0b','x'.repeat(100001)])
        await assert.rejects(context.showText(invalid))
    assert.deepEqual(receipts,[])
    await context.showText(sample)
    assert.deepEqual(receipts,[['received',true]])
    assert.equal(el('clipValue').textContent,sample)
    assert.equal(el('clipValue').innerHTML,undefined)
    assert.equal(el('clipPanel').hidden,false)
    assert.equal(el('openLink').hidden,true)
    assert.deepEqual(writes,[])
    await el('copy').onclick()
    if(mode==='granted'){
        assert.deepEqual(writes,[sample])
        assert.equal(el('copy').textContent,'Copied')
    } else {
        assert.deepEqual(writes,[])
        assert.equal(selected,sample)
        assert.equal(el('copy').textContent,'Copy')
    }
    assert.equal(receipts.length,1)
    for(const invalid of ['Read https://example.org', 'javascript:alert(1)', 'data:text/plain,x',
        'https://example.org@invalid.example/', 'https://example.org\nhttps://example.com', 'intent://app']) {
        assert.equal(context.webLink(invalid),null)
    }
    const link='https://example.org/a?x=1&y=2#test'
    assert.equal(context.webLink(' '+link+' '),link)
}
console.log('Clipboard display, copy, manual selection, URL policy and receipt tests passed')

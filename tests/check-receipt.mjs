// Standalone browser-side checks. No outside network or real card data.
import {strict as assert} from 'node:assert'
import {readFileSync} from 'node:fs'
import {runInNewContext} from 'node:vm'
import {webcrypto as crypto} from 'node:crypto'

const html=readFileSync(new URL('../android/app/src/main/assets/exchange.html',import.meta.url),'utf8')
const js=html.slice(html.indexOf('function clean(id)'),html.indexOf("el('form').onsubmit="))
const enc=new TextEncoder()
const context=(iv,kind)=>({name:'AES-GCM',iv,additionalData:enc.encode('Twinwave/1/example/'+kind)})
for(const mode of ['valid','missing','unrelated','corrupt','oversized','skip','rejected']){
    const key=await crypto.subtle.generateKey({name:'AES-GCM',length:256},false,['encrypt','decrypt'])
    const nodes={},requests=[],final=[]
    const el=id=>nodes[id]??={value:'',hidden:false}
    el('full').value='Անի Արամյան'
    el('phone').value='+374 00 000 000'
    const relay='https://example.invalid/relay'
    let replyIv
    const env={crypto,key,context,enc,AbortController,controller:new AbortController(),
        el,active:true,sending:false,receiptTarget:'inbox',setTimeout,clearTimeout,
        write:(id,key)=>{el(id).textContent=key},finish:(title,text)=>final.push([title,text]),relay,
        async fetch(url,options){
            requests.push(url)
            if(url===relay+'-reply'){
                assert.equal(options.method,'POST')
                replyIv=options.body.slice(0,12)
                return new Response(mode==='rejected'?'[ERROR] aborted':'[INFO] received successfully')
            }
            assert.equal(url,relay+'-accepted')
            assert.equal(final.length,0)
            if(mode==='missing')throw Error('disconnected')
            const iv=crypto.getRandomValues(new Uint8Array(12))
            const data=replyIv.slice()
            if(mode==='unrelated')data[0]^=1
            const body=new Uint8Array(await crypto.subtle.encrypt(context(iv,'accepted'),key,data))
            const all=new Uint8Array(mode==='oversized'?41:40)
            all.set(iv)
            all.set(body,12)
            if(mode==='corrupt')all[12]^=1
            return new Response(all)
        }}
    runInNewContext(js,env)
    await env.reply(mode==='skip')
    assert.equal(requests.length,['rejected','skip'].includes(mode)?1:2)
    assert.equal(final.length,1)
    assert.equal(final[0][0],mode==='valid'?'Contact sent':mode==='skip'?'All set':'No confirmation')
    if(mode!=='skip')assert.match(final[0][1],/Contact inbox/)
}
console.log('Passed 7 web reply receipt scenarios')

// Offline classifier and content-security-policy check. Run with Node.js.
import { readFileSync } from 'node:fs'
import { createHash } from 'node:crypto'
import { runInNewContext } from 'node:vm'
import { strict as assert } from 'node:assert'

const html = readFileSync(new URL('../android/app/src/main/assets/exchange.html',import.meta.url),'utf8')
const script = html.split('<script>')[1].split('</script>')[0]
const hash = createHash('sha256').update(script).digest('base64')
assert(html.includes("script-src 'sha256-"+hash+"'"))
assert(!html.includes('android-ok') && !html.includes('confirmAndroid'))
const check = script.slice(script.indexOf('function recognized('),script.indexOf('async function confirmAssist()'))
const iPhone='Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) Version/18.1 Mobile/15E148 Safari/604.1'
const mobile='Mozilla/5.0 (Linux; Android 10; K) Chrome/132.0 Mobile Safari/537.36'
const desktop='Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) Safari/604.1'
const cases=[
    [iPhone,null,'assist'],
    [iPhone.replace('iPhone;', 'iPad;'),null,'skip'],
    [desktop,null,'skip'],
    [mobile,'Pixel 9','pixel'],
    [mobile,'Google Pixel 10 Pro Fold','pixel'],
    [mobile,'Pixel 8a','pixel'],
    [mobile,'GUR25','quiet'],
    [mobile,'SM-S938B','assist'],
    [mobile,'23127PN0CG','assist'],
    [mobile,'SM-F956U1','assist'],
    [mobile,'XQ-DQ54','assist'],
    [mobile,'CPH2581','assist'],
    [mobile,'XT2347-1','assist'],
    [mobile,'ELE-L29','assist'],
    [mobile,'JAD-LX9','assist'], [mobile,'NOH-NX9','assist'], [mobile,'BRQ-AN00','assist'],
    [mobile,'HUAWEI P60 Pro','assist'], [mobile,'LNA-LX9','assist'],
    [mobile.replace('; K)', '; HUAWEI VOG-L29 Build/XYZ)'), 'denied','assist'],
    [mobile.replace('; K)', '; HUAWEI VOG-L29 Build/XYZ)'), 'Pixel 9','pixel'],
    [mobile,'SM-X810','skip'],
    [mobile,'Pixel 10 Pro Fold','pixel'],
    [mobile,'generic emulator','skip'],
    [mobile,'unrecognized-device','quiet'],
    [mobile,'OnePlus 12','assist'],
    [mobile,'Redmi Note 13','assist'],
    [mobile,'Samsung Pixel','pixel'],
    [mobile,'unknown','quiet'],
    [mobile,'K','quiet'],
    [mobile,null,'quiet'],
    [mobile,'','quiet'],
    [mobile.replace('; K)', '; Pixel 9 Pro Build/test)'),null,'pixel'],
    [mobile.replace('; K)', '; Moto G84 Build/test)'),null,'assist'],
    [mobile.replace('Mobile','Tablet'),'SM-S938B','skip'],
    [mobile,'denied','quiet'],
    [mobile,'delayed','quiet'],
    [mobile,'no-model','quiet'],
    [mobile,'HUAWEI MYSTERY','assist'],
    ['',null,'skip']
]
for (const [userAgent,model,expected] of cases) {
    const navigator={userAgent}
    if (model!==null) navigator.userAgentData={mobile:true,platform:'Android',getHighEntropyValues:async keys=>{
        assert.deepEqual(Array.from(keys),['model'])
        if (model==='denied') throw Error('unavailable')
        if(model==='delayed') return new Promise(()=>{})
        if(model==='no-model') return {}
        return {model}
    }}
    const result=await runInNewContext(check+'\nphonePolicy()',{navigator,setTimeout,clearTimeout})
    assert.equal(result,expected,'Unexpected classification for '+(model||userAgent))
}
console.log('Passed '+cases.length+' simulated browser profiles and script integrity check')

// Check the actual offline web page against the native palette.
const prefs=readFileSync(new URL('../android/app/src/main/java/app/twinwave/core/Presentation.kt',import.meta.url),'utf8')
const colors=[...prefs.matchAll(/([A-Z]+)\("[A-Za-z]+",0xff([a-f0-9]{6})\)/g)]
assert.equal(colors.length,4)
for (const [,name,hex] of colors) {
    const root=name==='MINT'?':root':':root[data-glow="'+name+'"]'
    const styles=html.split(root+'{').filter(block=>block.split('}')[0].includes('--glow:#'+hex))
    assert.equal(styles.length,1,'Android and browser color mismatch for '+name)
}
assert(html.includes('@media(prefers-reduced-motion:no-preference)'))
assert(html.includes('@media(prefers-color-scheme:dark)'))
assert(Buffer.byteLength(html)<=65536)
console.log('Matched all four native glow colors to the receiver')

const pairRule = runInNewContext(script.slice(script.indexOf('function pixelPair('),
    script.indexOf('async function chooseReceiver('))+';pixelPair')
for(const clip of [undefined,'','c','p']) {
    assert.equal(pairRule('T4Ah9_A-',clip),false)
    assert.equal(pairRule('T4Ph9_A-',clip),true)
}
for(const tag of ['','T4A','T4Aabcdef','T4Aab&bc','T4Xaaaaa']) {
    assert.equal(pairRule(tag,''),true)
    assert.equal(pairRule(tag,'c'),false)
}
console.log('Checked Pixel receiver with Android, Pixel and older sender markers')

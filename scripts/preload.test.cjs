const assert=require('node:assert/strict'), vm=require('node:vm'), fs=require('node:fs');
const src=fs.readFileSync('app/src/main/assets/media-bridge/preload.js','utf8');
async function hints({allowed=true,privateTab=false,hidden=false}={}) {
  let load;
  const urls=[];
  const location=new URL('https://site.test/news/now');
  const links=['/news/now','https://other.test/news/a','/logout','/news/download','/news/b?q=1',
    '/news/file.zip','/docs/delete','/news/one','/news/one','/blog/two','/posts/three'].map(href=>({
      href:new URL(href,location).href,hasAttribute:()=>false,getBoundingClientRect:()=>({width:20,height:20,bottom:20,top:0})
    }));
  vm.runInNewContext(src,{URL,location,innerHeight:500,document:{hidden,links,createElement:()=>({}),head:{appendChild:l=>urls.push(l.href)}},
    browser:{extension:{inIncognitoContext:privateTab},runtime:{sendNativeMessage:async()=>allowed}},
    window:{addEventListener:(_,f)=>load=f,requestIdleCallback:f=>f()}});
  if(load)await load();
  return urls;
}
(async()=>{
  assert.deepEqual(await hints(),['https://site.test/news/one','https://site.test/blog/two']);
  for(const opts of [{allowed:false},{privateTab:true},{hidden:true}])assert.deepEqual(await hints(opts),[]);
  console.log('Preload scope, budget, deduplication, visibility and opt-out passed');
})().catch(e=>{console.error(e);process.exitCode=1});

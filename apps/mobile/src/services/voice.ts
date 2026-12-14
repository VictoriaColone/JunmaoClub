declare const wx: {env:{USER_DATA_PATH:string}};
import {ref} from 'vue';
import {memberMediaUrl,requestMemberMedia} from './member-media';
import {playWebVoice} from '../../../../shared/voice';

const rate=16000;
const seconds=15;
const limit=rate*seconds;
export type Recorder = {stop:()=>void;cancel:()=>void};
type Captured = (pcm:ArrayBuffer)=>void;
type Failure = (message:string)=>void;

export function wave(samples:ArrayBuffer){
  const bytes=new Uint8Array(44+samples.byteLength);
  const view=new DataView(bytes.buffer);
  function label(offset:number,value:string){
    for(let i=0;i<value.length;i++)bytes[offset+i]=value.charCodeAt(i);
  }
  label(0,'RIFF');view.setUint32(4,36+samples.byteLength,true);label(8,'WAVEfmt ');
  view.setUint32(16,16,true);view.setUint16(20,1,true);view.setUint16(22,1,true);
  view.setUint32(24,rate,true);view.setUint32(28,rate*2,true);
  view.setUint16(32,2,true);view.setUint16(34,16,true);
  label(36,'data');view.setUint32(40,samples.byteLength,true);
  bytes.set(new Uint8Array(samples),44);
  return bytes.buffer;
}

// #ifdef MP-WEIXIN
// WeChat has one global recorder. Keep one pair of listeners across page visits.
let manager: ReturnType<typeof uni.getRecorderManager>|undefined;
let capture:{done:Captured;error:Failure;cancelled:boolean}|undefined;
function recorderManager(){
  if(manager)return manager;
  manager=uni.getRecorderManager();
  manager.onError(()=>{
    const pending=capture;capture=undefined;
    if(pending&&!pending.cancelled)pending.error('录音失败，请在小程序设置中允许使用麦克风');
  });
  manager.onStop(result=>{
    const pending=capture;capture=undefined;
    const files=uni.getFileSystemManager();
    try{
      if(!pending||pending.cancelled)return;
      const raw=files.readFileSync(result.tempFilePath);
      if(typeof raw==='string')throw new Error();
      pending.done(raw.slice(0,Math.min(limit*2,raw.byteLength-raw.byteLength%2)));
    }catch{pending?.error('无法读取录音，请重新录制');}
    finally{if(result.tempFilePath)files.unlink({filePath:result.tempFilePath});}
  });
  return manager;
}
// #endif

export async function recordVoice(done:Captured,error:Failure):Promise<Recorder>{
  stopVoice();
  // #ifdef MP-WEIXIN
  if(capture)throw new Error('录音设备正在使用中，请稍后重试');
  const recorder=recorderManager();
  const pending={done,error,cancelled:false};
  capture=pending;
  try{
    recorder.start({format:'PCM',sampleRate:16000,numberOfChannels:1,encodeBitRate:48000,duration:15000});
  }catch(e){capture=undefined;throw e;}
  return {stop(){if(capture===pending)recorder.stop();},cancel(){pending.cancelled=true;if(capture===pending)recorder.stop();}};
  // #endif
  // #ifdef H5
  if(!navigator.mediaDevices?.getUserMedia||!window.AudioContext)throw new Error('当前浏览器无法录音，请用 HTTPS 或小程序打开');
  const context=new AudioContext();
  let stream:MediaStream|undefined;
  try{
    await context.resume();
    const mic=await navigator.mediaDevices.getUserMedia({audio:{channelCount:1},video:false});
    stream=mic;
    const source=context.createMediaStreamSource(mic);
    // Raw mono samples avoid browser-dependent container/codecs. Bound the buffer even on a throttled tab.
    const processor=context.createScriptProcessor(2048,1,1);
    const samples=new Int16Array(limit);
    const ratio=context.sampleRate/rate;
    let count=0,read=0,closed=false;
    const timer=setTimeout(()=>finish(true),seconds*1000);
    function finish(save:boolean){
      if(closed)return;
      closed=true;
      clearTimeout(timer);
      processor.onaudioprocess=null;
      source.disconnect();processor.disconnect();
      stream?.getTracks().forEach(track=>track.stop());
      void context.close();
      if(save)done(samples.slice(0,count).buffer);
    }
    processor.onaudioprocess=event=>{
      const data=event.inputBuffer.getChannelData(0);
      while(count<limit&&read<data.length){
        const sample=Math.max(-1,Math.min(1,data[Math.floor(read)]));
        samples[count++]=Math.round(sample*32767);
        read+=ratio;
      }
      read-=data.length;
      if(count===limit)finish(true);
    };
    source.connect(processor);processor.connect(context.destination);
    return {stop:()=>finish(true),cancel:()=>finish(false)};
  }catch{
    stream?.getTracks().forEach(track=>track.stop());
    void context.close();
    throw new Error('无法录音，请允许浏览器使用麦克风后重试');
  }
  // #endif
}

export const playing=ref(''),voiceLoading=ref(false),voiceSeconds=ref(0);
let teardown:(()=>void)|undefined,generation=0;
export function stopVoice(){
  generation++;
  const close=teardown;
  teardown=undefined;
  playing.value='';
  voiceLoading.value=false;
  voiceSeconds.value=0;
  close?.();
}

export async function toggleVoice(key:string,url:string,pcm?:string){
  const same=playing.value===key;
  stopVoice();
  if(same)return;
  const revision=generation;
  playing.value=key;
  voiceLoading.value=true;
  function ended(){if(revision===generation)stopVoice();}
  function progress(seconds:number){
    if(revision!==generation)return;
    voiceLoading.value=false;
    voiceSeconds.value=seconds;
  }
  function failed(){
    if(revision!==generation)return;
    stopVoice();
    uni.showToast({title:'语音播放失败，请重试',icon:'none'});
  }
  try{
    const draft=pcm||(url.startsWith('mock-pcm:')?url.slice(9):'');
    const wav=draft?wave(uni.base64ToArrayBuffer(draft)):null;
    const source=wav?'':memberMediaUrl(import.meta.env.VITE_API_BASE_URL||'/api',url,'voice');
    if(!source&&!wav)throw new Error();
    // #ifdef H5
    teardown=playWebVoice(wav?URL.createObjectURL(new Blob([wav],{type:'audio/wav'})):source,progress,ended,failed);
    // #endif
    // #ifdef MP-WEIXIN
    const data=wav||await requestMemberMedia(source,'voice');
    if(revision!==generation)return;
    const file=wx.env.USER_DATA_PATH+'/club-intro-'+revision+'.wav';
    const fs=uni.getFileSystemManager();
    const player=uni.createInnerAudioContext();
    teardown=()=>{
      player.destroy();
      fs.unlink({filePath:file});
    };
    fs.writeFileSync(file,data);
    player.onEnded(ended);
    player.onError(failed);
    player.onPlay(()=>progress(0));
    player.onTimeUpdate(()=>progress(player.currentTime));
    player.src=file;
    player.play();
    // #endif
  }catch{failed();}
}

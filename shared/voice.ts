// A decorative meter. Its fill follows the player's clock.
export const voiceBars=[6,12,18,9,14,22,15,8,12,17,10,5,9,15,20,13,8,11,19,24,16,10,6,11,16,9,14,19,13,7,10,5];
export function durationSeconds(ms?:number|null){
  return Math.max(1,Math.ceil((ms||0)/1000));
}
export function playedBars(seconds:number,ms:number|undefined|null,count:number){
  return Math.min(count,Math.floor(Math.max(0,seconds)*1000*count/Math.max(1,ms||0)));
}
export function playWebVoice(source:string,onProgress:(time:number)=>void,onEnd:()=>void,onError:()=>void){
  const audio=new Audio(source);
  let stopped=false;
  audio.onplaying=audio.ontimeupdate=()=>onProgress(audio.currentTime);
  audio.onended=onEnd;
  audio.onerror=onError;
  void audio.play().catch(()=>{if(!stopped)onError();});
  return ()=>{
    stopped=true;
    audio.onerror=audio.onended=audio.ontimeupdate=audio.onplaying=null;
    audio.pause();
    audio.removeAttribute('src');
    audio.load();
    if(source.startsWith('blob:'))URL.revokeObjectURL(source);
  };
}

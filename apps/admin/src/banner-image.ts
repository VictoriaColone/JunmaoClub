export type ImagePart='cover'|'activity'|'share'|'product';

// Keep whole posters. Center-crop carousel covers to 4:1 share cards to 5:4 and products to 1:1.
export function bannerFrame(w:number,h:number,part:ImagePart){
  if(!w||!h||w*h>48_000_000)throw new Error('图片尺寸过大或无效，请换一张图片');
  const ratio=part==='cover'?4:part==='share'?5/4:part==='product'?1:0;
  const width=ratio?Math.min(w,h*ratio):w,height=ratio?width/ratio:h;
  const maxWidth=part==='cover'?1240:part==='share'?1000:part==='product'?640:1080;
  const scale=Math.min(1,maxWidth/width,9600/height,Math.sqrt(8_000_000/(width*height)));
  return {x:(w-width)/2,y:(h-height)/2,width,height,
    outWidth:Math.max(1,Math.floor(width*scale)),outHeight:Math.max(1,Math.floor(height*scale))};
}

export async function compressBanner(file:File,part:ImagePart){
  if(!['image/jpeg','image/png','image/webp'].includes(file.type)||file.size>12*1024*1024)
    throw new Error('请选择 12 MB 以内的 JPG、PNG 或 WebP 图片');
  const url=URL.createObjectURL(file),img=new Image();
  try{
    img.src=url;
    await img.decode().catch(()=>{throw new Error('无法读取这张图片，请重新选择');});
    const frame=bannerFrame(img.naturalWidth,img.naturalHeight,part);
    const canvas=document.createElement('canvas'),ctx=canvas.getContext('2d');
    if(!ctx)throw new Error('当前浏览器不支持图片处理');
    // A square JPEG plus the remaining product fields must fit the 64 KiB JSON limit.
    const limit=(part==='product'?45:part==='cover'?128:420)*1024;
    for(const scale of [1,.85,.7,.55,.4]){
      canvas.width=Math.max(1,Math.floor(frame.outWidth*scale));
      canvas.height=Math.max(1,Math.floor(frame.outHeight*scale));
      ctx.fillStyle='#13151c';ctx.fillRect(0,0,canvas.width,canvas.height);
      ctx.imageSmoothingQuality='high';
      ctx.drawImage(img,frame.x,frame.y,frame.width,frame.height,0,0,canvas.width,canvas.height);
      for(const quality of [.91,.82,.72,.62]){
        const data=canvas.toDataURL('image/jpeg',quality);
        if(data.startsWith('data:image/jpeg;base64,')&&data.length*3/4<=limit)return data;
      }
    }
    throw new Error('图片过大，请压缩后重试');
  }finally{URL.revokeObjectURL(url);}
}

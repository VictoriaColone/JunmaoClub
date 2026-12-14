declare const wx: {env:{USER_DATA_PATH:string}};
export function copyText(value?: string | null) {
  const data = value?.trim();
  if (data) uni.setClipboardData({data, fail: () => uni.showToast({title:'复制失败，请重试',icon:'none'})});
}

export function previewPicture(source?: string) {
  if (!source) return;
  let url = source;
  // #ifdef MP-WEIXIN
  if (source.startsWith('data:image/')) {
    try {
      url = wx.env.USER_DATA_PATH + '/club-preview.jpg';
      uni.getFileSystemManager().writeFileSync(url, source.slice(source.indexOf(',')+1), 'base64');
    } catch {
      uni.showToast({title:'图片预览失败',icon:'none'});
      return;
    }
  }
  // #endif
  uni.previewImage({urls:[url],current:0});
}

/** H5 also dispatches tap when a long press ends. Only consume that gesture's tap. */
export function copyGesture(){
  let copied=false;
  return {
    begin(){copied=false;},
    hold(value?:string){
      copied=!!value;
      copyText(value);
    },
    consume(){
      const handled=copied;
      copied=false;
      return handled;
    }
  };
}

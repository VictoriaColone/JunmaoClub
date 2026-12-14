/** Deep links and H5 reloads can leave uni-app with no previous route. */
export function backToParent(fallback = '/pages/index/index') {
  const home = () => uni.reLaunch({url: fallback});
  if (getCurrentPages().length > 1) uni.navigateBack({delta: 1, fail: home});
  else home();
}

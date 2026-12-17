import {shallowRef} from 'vue';
import {onBackPress,onHide,onResize,onShow} from '@dcloudio/uni-app';
import {shareHome} from './mini-share';
import type ClientPage from '../components/ClientPage.vue';

// Register page lifecycle events on each native route, not on the reusable component.
export function useClientPage(){
  const clientPage=shallowRef<InstanceType<typeof ClientPage>>();
  onShow(()=>clientPage.value?.showPage());
  onHide(()=>clientPage.value?.hidePage());
  onResize(()=>clientPage.value?.resizePage());
  onBackPress(event=>event.from==='navigateBack'?false:clientPage.value?.handleBack()??false);
  return {clientPage,sharePage:shareHome};
}

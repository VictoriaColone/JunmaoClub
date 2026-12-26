<script lang="ts">
import { defineComponent } from 'vue';
// #ifdef MP-WEIXIN
import { api, httpMode, useIdentity } from './store';
import { isTimelinePreview, refreshShareCard } from './services/mini-share';
// #endif

export default defineComponent({
  // #ifdef MP-WEIXIN
  onShow() {
    if (httpMode&&!isTimelinePreview()) {
      void refreshShareCard(() => api.shareCard(), import.meta.env.VITE_API_BASE_URL || '');
      useIdentity().refreshWechatRefundSession();
    }
  },
  // #endif
});
</script>
<style src="../../../shared/theme.css"></style>
<style lang="scss">
@use "./styles/press-feedback";

// uni-app paints an untyped disabled button light grey, even without a press.
button[disabled]:not([type]),
button[disabled][type="default"] {
  background-color: transparent;
  color: var(--club-secondary);
}
button.primary[disabled],
button.secondary[disabled],
button.order-action[disabled],
button.invite[disabled] {
  background-color: var(--club-raised);
  color: var(--club-secondary);
  opacity: 1;
}
button.club-refresh[disabled] {
  background: transparent;
  opacity: .65;
}

/* #ifdef H5 */
// uni.showModal renders outside the page. Keep its buttons clear on touch.
.uni-modal .uni-modal__btn:active {
  background-color: transparent;
  opacity: .84;
}
/* #endif */

/* #ifdef MP-WEIXIN */
/* The WebView can highlight a nested tap target independently of the page. */
view, button, text, image, navigator, scroll-view, input, textarea {
  -webkit-tap-highlight-color: transparent;
}
/* #endif */
</style>
<style>
page{height:100%;overflow:hidden;background:#101218;color:#f5f5f7;font-family:Inter,-apple-system,BlinkMacSystemFont,"PingFang SC","Microsoft YaHei",sans-serif;font-size:14px}button{margin:0;font:inherit;line-height:1.4;border:0;border-radius:0;padding:0;background:transparent;color:inherit}button:after{border:0}input,textarea{font:inherit}button[disabled]{opacity:.45}view,text,button,input,textarea,scroll-view{box-sizing:border-box}.field-placeholder{color:#768196}
/* #ifdef H5 */
html,body,#app,uni-app,uni-page,uni-page-wrapper,uni-page-body,uni-page[data-type] uni-page-body{background-color:var(--club-bg,#101218);height:100%;min-height:0;overflow:hidden;overscroll-behavior:none}*{box-sizing:border-box}::-webkit-scrollbar{width:4px;height:3px}::-webkit-scrollbar-thumb{background:#3b3e48;border-radius:4px}a{color:inherit;text-decoration:none}
/* #endif */
</style>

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

/* Keep the console's shared palette independent of the mobile surfaces. */
/* #ifdef H5 */
:root,
/* #endif */
page, .mobile-app {
  --club-bg: #f1f5f4;
  --club-surface: #ffffff;
  --club-raised: #e6edeb;
  --club-border: #dce5e2;
  --club-text: #102721;
  --club-secondary: #465c56;
  --club-muted: #556963;
  --club-primary: #00675d;
  --club-primary-hover: #004e46;
  --club-tint: #dcf3eb;
  --club-link: #245664;
  --club-wash: #e6f0f2;
  --club-success: #087044;
  --club-success-bg: #e1f5e9;
  --club-warning: #874600;
  --club-warning-bg: #fff1d9;
  --club-price: #bf3b30;
  --club-danger: #b3213c;
  --club-danger-bg: #ffebef;
  --club-radius: 22px;
  --club-radius-sm: 14px;
  --club-pill: 999px;
  --club-gutter: 18px;
  --club-column: 540px;
  --club-elevation: 0 2px 5px rgba(13,44,36,.06), 0 6px 18px rgba(13,44,36,.04);
  --club-glass: rgba(250,253,252,.97);
  --club-reflection: linear-gradient(156deg, rgba(255,255,255,.56), rgba(255,255,255,.04) 48%, rgba(200,234,224,.2));
  --club-backdrop: blur(22px) saturate(165%);
  --club-dock-inset: calc(94px + var(--club-safe-bottom,env(safe-area-inset-bottom,0px)));
}

/* #ifdef H5 */
@supports ((backdrop-filter: blur(1px)) or (-webkit-backdrop-filter: blur(1px))) {
  :root, page, .mobile-app { --club-glass: rgba(249,253,252,.86); }
}
/* #endif */
/* #ifdef MP-WEIXIN */
page, .mobile-app { --club-glass: rgba(249,253,252,.92); }
/* #endif */

@media (prefers-reduced-transparency: reduce), (prefers-contrast: more) {
  /* #ifdef H5 */
  :root,
  /* #endif */
  page, .mobile-app {
    --club-glass: var(--club-surface);
    --club-reflection: none;
    --club-backdrop: none;
  }
}

@media (max-width: 359px) {
  page, .mobile-app { --club-gutter: 13px; }
}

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
page{height:100%;overflow:hidden;background:#f1f5f4;color:var(--club-text);font-family:system-ui,-apple-system,BlinkMacSystemFont,"PingFang SC","Microsoft YaHei",sans-serif;font-size:14px}button{margin:0;font:inherit;line-height:1.4;border:0;border-radius:0;padding:0;background:transparent;color:inherit}button:after{border:0}input,textarea{font:inherit}button[disabled]{opacity:.45}view,text,button,input,textarea,scroll-view{box-sizing:border-box}.field-placeholder{color:var(--club-muted)}
/* #ifdef H5 */
html,body,#app,uni-app,uni-page,uni-page-wrapper,uni-page-body,uni-page[data-type] uni-page-body{background-color:var(--club-bg,#f1f5f4);height:100%;min-height:0;overflow:hidden;overscroll-behavior:none}*{box-sizing:border-box}::-webkit-scrollbar{width:4px;height:3px}::-webkit-scrollbar-thumb{background:#adbfba;border-radius:4px}a{color:inherit;text-decoration:none}
/* #endif */
</style>

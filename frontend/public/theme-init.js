// 防闪烁（16.13）：首帧前按存储选择 + 系统偏好设置 data-theme，避免深色用户首帧闪白。
// 逻辑与 src/shared/theme 的解析口径同构；解析失败按明亮回退。
// 独立文件而非内联脚本：生产 CSP 的 script-src 保持 'self'，不放开 'unsafe-inline'。
;(function () {
  var theme = 'light'
  try {
    var stored = window.localStorage.getItem('kb.theme')
    var mode = stored === 'light' || stored === 'dark' || stored === 'system' ? stored : 'system'
    var systemDark = window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches
    if (mode === 'dark' || (mode === 'system' && systemDark)) {
      theme = 'dark'
    }
  } catch (error) {
    theme = 'light'
  }
  document.documentElement.dataset.theme = theme
})()

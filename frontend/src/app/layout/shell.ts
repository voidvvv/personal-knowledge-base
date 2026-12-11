/**
 * 外壳窄屏断点的唯一来源（D73 / 02·19.4）：窗口不窄于 768px 为桌面形态（固定侧边栏），
 * 窄于 768px 切窄屏形态（抽屉导航）。组件按此值构造 matchMedia 查询串（见 useNarrowScreen）。
 * 样式侧不写媒体查询——窄屏专属外观由组件按同一常量算出的形态驱动（抽屉/类名），
 * 因此「768」这个数字全工程只在此处出现一次。
 */
export const SHELL_DESKTOP_MIN_PX = 768

/**
 * 窄屏判定查询串：宽 < 768px。max-width 用 767px 是「窄于 768」的整数像素写法
 * （757.5 之类的小数视口按桌面处理，与「窄于 768」的语义在同一像素网格上无差别）。
 */
export const SHELL_NARROW_MEDIA_QUERY = `(max-width: ${SHELL_DESKTOP_MIN_PX - 1}px)`

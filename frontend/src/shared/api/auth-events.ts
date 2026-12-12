/** 全部同域私有接口在 401 时广播该事件，由登录态 Provider 统一转回登录页。 */
export const API_UNAUTHORIZED_EVENT = 'kb:unauthorized'

export function notifyUnauthorized(): void {
  if (typeof window === 'undefined') return
  window.dispatchEvent(new CustomEvent(API_UNAUTHORIZED_EVENT))
}

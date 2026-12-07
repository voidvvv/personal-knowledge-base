import { act, render } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { useChatAutoScroll } from './useChatAutoScroll'

/**
 * 自动滚动口径（任务 6）：内容不高过可视区时不滚动；高过且用户停在底部时跟随到底部；
 * 用户往上翻过（离底超过阈值）后不抢滚动；用户翻回底部附近恢复跟随。
 */

function Harness(props: { contentKey: string; children?: React.ReactNode }) {
  const { containerRef } = useChatAutoScroll(props.contentKey)
  return (
    <div ref={containerRef} data-testid="scroll-box">
      {props.children}
    </div>
  )
}

function pinGeometry(el: HTMLElement, scrollHeight: number, clientHeight: number) {
  Object.defineProperty(el, 'scrollHeight', { configurable: true, value: scrollHeight })
  Object.defineProperty(el, 'clientHeight', { configurable: true, value: clientHeight })
}

describe('useChatAutoScroll', () => {
  it('contentFits_noScrolling', () => {
    const { getByTestId, rerender } = render(<Harness contentKey="a" />)
    const el = getByTestId('scroll-box')
    pinGeometry(el, 300, 500)
    rerender(<Harness contentKey="b" />)
    expect(el.scrollTop).toBe(0)
  })

  it('overflow_pinned_followsToBottom', () => {
    const { getByTestId, rerender } = render(<Harness contentKey="a" />)
    const el = getByTestId('scroll-box')
    pinGeometry(el, 1000, 500)
    rerender(<Harness contentKey="b" />)
    expect(el.scrollTop).toBe(1000)
  })

  it('userScrolledUp_doesNotGrabScroll', () => {
    const { getByTestId, rerender } = render(<Harness contentKey="a" />)
    const el = getByTestId('scroll-box')
    pinGeometry(el, 1000, 500)
    act(() => {
      el.scrollTop = 100
      el.dispatchEvent(new Event('scroll'))
    })
    rerender(<Harness contentKey="b" />)
    expect(el.scrollTop).toBe(100)
  })

  it('userReturnsToBottom_resumesFollow', () => {
    const { getByTestId, rerender } = render(<Harness contentKey="a" />)
    const el = getByTestId('scroll-box')
    pinGeometry(el, 1000, 500)
    act(() => {
      el.scrollTop = 100
      el.dispatchEvent(new Event('scroll'))
    })
    rerender(<Harness contentKey="b" />)
    expect(el.scrollTop).toBe(100)
    act(() => {
      el.scrollTop = 500
      el.dispatchEvent(new Event('scroll'))
    })
    rerender(<Harness contentKey="c" />)
    expect(el.scrollTop).toBe(1000)
  })
})

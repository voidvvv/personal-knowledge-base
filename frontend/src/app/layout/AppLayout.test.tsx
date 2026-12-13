import { MemoryRouter } from 'react-router';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it } from 'vitest';
import { APP_VERSION } from '@/app/version';
import { AuthProvider } from '@/features/auth/AuthProvider';
import { useUiStore } from '@/stores/uiStore';
import { AppLayout } from './AppLayout';
import { SHELL_NARROW_MEDIA_QUERY } from './shell';

const renderLayout = (initialEntry = '/') => {
  render(
    <AuthProvider>
      <MemoryRouter initialEntries={[initialEntry]}>
        <AppLayout />
      </MemoryRouter>
    </AuthProvider>,
  );
};

/** 布局骨架（16.13.6/16.13.7）：六项导航（docs/05 增加备忘）、品牌标、顶栏页名、折叠按钮；折叠状态走 uiStore。 */
describe('AppLayout', () => {
  it('rendersNavigationAndCollapseButton', () => {
    renderLayout();
    for (const label of ['总览', '知识库', '文档管理', '备忘', '引用问答', 'MCP 管理', '知识 Wiki']) {
      expect(screen.getByRole('radio', { name: label })).toBeInTheDocument();
    }
    expect(screen.getByLabelText('精简导航')).toBeInTheDocument();
  });

  it('menuItems_renderSemanticIcons', () => {
    renderLayout();
    const menuItems = screen.getAllByRole('radio');
    expect(menuItems).toHaveLength(7);
    for (const item of menuItems) {
      // 16.13.7：沿用 @ant-design/icons 线性图标（aria-hidden，不影响可访问名）。
      expect(item.querySelector('.anticon')).not.toBeNull();
    }
  });

  it('brandMark_isGradientSquareGlyph_andExpandedText', () => {
    renderLayout();
    const mark = screen.getByTestId('kb-brand-mark');
    expect(mark).toHaveClass('kb-brand-mark');
    expect(mark).toHaveTextContent('知');
    expect(screen.getByText('个人知识库')).toBeInTheDocument();
  });

  it('collapsed_keepsMark_hidesBrandText', async () => {
    const user = userEvent.setup();
    renderLayout();
    await user.click(screen.getByLabelText('精简导航'));
    expect(screen.getByTestId('kb-brand-mark')).toBeInTheDocument();
    expect(screen.queryByText('个人知识库')).toBeNull();
    await user.click(screen.getByLabelText('精简导航'));
    expect(screen.getByText('个人知识库')).toBeInTheDocument();
  });

  it('topbarShowsCurrentPageTitle', () => {
    renderLayout('/documents');
    const banner = screen.getByRole('banner');
    expect(within(banner).getByText('文档管理')).toBeInTheDocument();
    expect(
      within(banner).getByRole('radio', { name: '文档管理', checked: true }),
    ).toBeInTheDocument();
  });

  /** 裁决 2：侧栏「工作区」分组标签（展开可见、折叠隐藏）。 */
  it('workspaceLabel_visibleExpanded_hiddenCollapsed', async () => {
    useUiStore.setState({ isSidebarCollapsed: false, selectedCategoryIds: [] });
    const user = userEvent.setup();
    renderLayout();
    expect(screen.getByText('工作区')).toBeInTheDocument();
    await user.click(screen.getByLabelText('精简导航'));
    expect(screen.queryByText('工作区')).toBeNull();
  });

  /** 裁决 2：侧栏版本脚注=包信息版本 + 本地运行（不写死版本号；折叠隐藏）。 */
  it('sidebarFoot_showsPackageVersionAndLocalNote_hiddenCollapsed', async () => {
    useUiStore.setState({ isSidebarCollapsed: false, selectedCategoryIds: [] });
    const user = userEvent.setup();
    renderLayout();
    const foot = document.querySelector('.kb-side-foot');
    expect(foot).not.toBeNull();
    expect(foot?.textContent).toContain(APP_VERSION);
    expect(foot?.textContent).toContain('本地运行');
    expect(foot?.textContent).not.toContain('数据保存在本机');
    await user.click(screen.getByLabelText('精简导航'));
    expect(document.querySelector('.kb-side-foot')).toBeNull();
  });
});

/**
 * 窄屏形态（D73/19.4/FR-K14）：窗口窄于 shell.ts 的断点常量时固定侧边栏换成抽屉。
 * 断言方式照本文件既有用例（角色定位 + getByLabelText）。断点查询串取自 shell.ts，
 * 不在测试里写第二个 768。
 */
describe('AppLayout 窄屏（D73/19.4）', () => {
  const originalMatchMedia = window.matchMedia;

  /** 仅让外壳的窄屏查询命中（其余查询照全局桩返回不命中）。 */
  function stubNarrowScreen(): void {
    const stub = (query: string): MediaQueryList => ({
      matches: query === SHELL_NARROW_MEDIA_QUERY,
      media: query,
      onchange: null,
      addListener: () => undefined,
      removeListener: () => undefined,
      addEventListener: () => undefined,
      removeEventListener: () => undefined,
      dispatchEvent: () => false,
    });
    window.matchMedia = stub as unknown as typeof window.matchMedia;
  }

  /** 可派发 change 事件的桩：同一查询返回同一对象（组件初始化与 effect 注册共享监听器），
   * 监听器记录在案供「跨断点实时切换形态」用例触发。 */
  function stubSwitchableMedia(): MediaQueryList[] {
    const lists: MediaQueryList[] = [];
    const byQuery = new Map<string, MediaQueryList>();
    const stub = (query: string): MediaQueryList => {
      const cached = byQuery.get(query);
      if (cached !== undefined) {
        return cached;
      }
      const matches = query === SHELL_NARROW_MEDIA_QUERY;
      const listeners: Array<(event: { matches: boolean }) => void> = [];
      const list = {
        matches,
        media: query,
        onchange: null,
        addListener: () => undefined,
        removeListener: () => undefined,
        addEventListener: (_type: string, listener: (event: { matches: boolean }) => void) => {
          listeners.push(listener);
        },
        removeEventListener: () => undefined,
        dispatchEvent: () => false,
      };
      (list as unknown as { __fire: (matches: boolean) => void }).__fire = (matches: boolean) => {
        for (const listener of listeners) {
          listener({ matches });
        }
      };
      lists.push(list as unknown as MediaQueryList);
      byQuery.set(query, list as unknown as MediaQueryList);
      return list as unknown as MediaQueryList;
    };
    window.matchMedia = stub as unknown as typeof window.matchMedia;
    return lists;
  }

  afterEach(() => {
    window.matchMedia = originalMatchMedia;
  });

  it('narrow_showsHamburger_notFixedSider', () => {
    stubNarrowScreen();
    renderLayout();
    expect(screen.getByLabelText('打开导航')).toBeInTheDocument();
    expect(screen.queryByLabelText('精简导航')).toBeNull();
    expect(document.querySelector('.orbit-nav')).toBeNull();
  });

  it('narrow_openDrawer_showsSixNavItems', async () => {
    stubNarrowScreen();
    const user = userEvent.setup();
    renderLayout();
    await user.click(screen.getByLabelText('打开导航'));
    for (const label of ['总览', '知识库', '文档管理', '备忘', '引用问答', 'MCP 管理', '知识 Wiki']) {
      expect(screen.getByRole('menuitem', { name: label })).toBeInTheDocument();
    }
    // 抽屉有读屏名（评审 F3）：role=dialog、名「导航」。
    expect(screen.getByRole('dialog', { name: '导航' })).toBeInTheDocument();
  });

  /** 点一项以后抽屉收起、页面切过去：本测试无 Routes，用顶栏页名（resolvePageTitle）断言切换。 */
  it('narrow_selectItem_closesDrawerAndSwitchesPage', async () => {
    stubNarrowScreen();
    const user = userEvent.setup();
    renderLayout();
    await user.click(screen.getByLabelText('打开导航'));
    await user.click(screen.getByRole('menuitem', { name: '备忘' }));
    // 抽屉经 rc-motion 收起有动画期：等菜单项真正离场再断言收起。
    await waitFor(() => {
      expect(screen.queryByRole('menuitem', { name: '备忘' })).toBeNull();
    });
    const banner = screen.getByRole('banner');
    expect(within(banner).getByText('备忘')).toBeInTheDocument();
  });

  /** 桌面宽度：没有汉堡按钮，固定侧边栏照旧（全局 matchMedia 桩默认桌面形态）。 */
  it('desktop_hasNoHamburger_showsOrbitNav', () => {
    renderLayout();
    expect(screen.queryByLabelText('打开导航')).toBeNull();
    expect(screen.getByLabelText('精简导航')).toBeInTheDocument();
    expect(document.querySelector('.orbit-nav')).not.toBeNull();
  });

  /** 选中高亮（评审 F2）：当前页对应菜单项带 ant-menu-item-selected（桌面侧边栏与抽屉同一逻辑）。 */
  it('menuHighlightsCurrentPage', () => {
    renderLayout('/memos');
    expect(screen.getByRole('radio', { name: '备忘' })).toHaveAttribute('aria-checked', 'true');
    expect(screen.getByRole('radio', { name: '总览' })).not.toHaveAttribute('aria-checked', 'true');
  });

  /**
   * 跨断点实时切换形态、不刷新（19.4；评审 F1 修正后的语义）：
   * 窄屏起家（窄屏查询 matches=true）→ 窗口变宽（matches 翻 false）→ 桌面形态；
   * 再变窄（matches 翻 true）→ 回窄屏形态。两个方向各断言一次。
   * 语义对齐真实 matchMedia：matches 指「窄屏查询当前是否命中」，不再取反。
   */
  it('crossingBreakpoint_switchesFormBothWays', async () => {
    const lists = stubSwitchableMedia();
    renderLayout();
    expect(screen.getByLabelText('打开导航')).toBeInTheDocument();
    const narrowList = lists.find((list) => list.media === SHELL_NARROW_MEDIA_QUERY);
    if (narrowList === undefined) {
      throw new Error('桩未登记外壳窄屏查询');
    }
    const fireNarrow = (matches: boolean): void => {
      (narrowList as unknown as { __fire: (matches: boolean) => void }).__fire(matches);
    };
    // 窄→宽：matches 翻 false → 桌面形态（折叠按钮 + 固定侧边栏，汉堡离场）。
    fireNarrow(false);
    await waitFor(() => {
      expect(screen.getByLabelText('精简导航')).toBeInTheDocument();
    });
    expect(screen.queryByLabelText('打开导航')).toBeNull();
    expect(document.querySelector('.orbit-nav')).not.toBeNull();
    // 宽→窄：matches 翻 true → 回窄屏形态（汉堡回来，固定侧边栏离场）。
    fireNarrow(true);
    await waitFor(() => {
      expect(screen.getByLabelText('打开导航')).toBeInTheDocument();
    });
    expect(screen.queryByLabelText('精简导航')).toBeNull();
    expect(document.querySelector('.orbit-nav')).toBeNull();
  });
});

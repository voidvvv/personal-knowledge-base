import { MonitorOutlined, MoonOutlined, SunOutlined } from '@/shared/icons'
import { Button, Dropdown, Segmented } from 'antd'
import { MESSAGES } from '@/i18n/zh-CN'
import { parseStoredThemeMode } from '@/shared/theme/types'
import { useThemeStore } from '@/stores/themeStore'
import type { ThemeMode } from '@/shared/theme/types'

interface ThemeOption {
  readonly value: ThemeMode
  readonly label: string
  readonly icon: React.ReactNode
}

interface ThemeSwitchProps {
  readonly compact?: boolean
}

const THEME_OPTIONS = [
  { value: 'light', label: MESSAGES.theme.light, icon: <SunOutlined /> },
  { value: 'dark', label: MESSAGES.theme.dark, icon: <MoonOutlined /> },
  { value: 'system', label: MESSAGES.theme.system, icon: <MonitorOutlined /> },
] as const satisfies readonly ThemeOption[]

export function ThemeSwitch({ compact = false }: ThemeSwitchProps) {
  const mode = useThemeStore((state) => state.mode)
  const setMode = useThemeStore((state) => state.setMode)

  const handleChange = (value: string | number): void => {
    // Boundary validation: only the three known modes pass through to the store.
    const mode = parseStoredThemeMode(value)
    if (mode !== null) {
      setMode(mode)
    }
  }

  if (compact) {
    const current = THEME_OPTIONS.find((option) => option.value === mode) ?? THEME_OPTIONS[2]
    return (
      <Dropdown
        trigger={['click']}
        placement="bottomRight"
        autoFocus
        menu={{
          className: 'folio-theme-menu',
          selectable: true,
          selectedKeys: [mode],
          items: THEME_OPTIONS.map(({ value, label, icon }) => ({ key: value, label, icon })),
          onClick: ({ key }) => handleChange(key),
        }}
      >
        <Button
          type="text"
          className="folio-theme-trigger kb-touch-target"
          aria-haspopup="menu"
          aria-label={MESSAGES.theme.label + '，' + current.label}
          icon={current.icon}
        />
      </Dropdown>
    )
  }

  return (
    <Segmented
      value={mode}
      onChange={handleChange}
      options={THEME_OPTIONS.map(({ value, label, icon }) => ({
        value,
        label: (
          <span className="kb-theme-option">
            <span className="kb-theme-option-icon" aria-hidden="true">
              {icon}
            </span>
            <span className="kb-theme-option-text">{label}</span>
          </span>
        ),
      }))}
      aria-label={MESSAGES.theme.label}
      className="kb-theme-switch"
    />
  )
}

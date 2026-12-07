import { describe, expect, it } from 'vitest'
import { MESSAGES } from '@/i18n/zh-CN'
import { parseMcpAddress } from './address'

/**
 * 16.12 地址解析表：完整网址原样使用（无路径补 /mcp）；IP、localhost、内网主机名与
 * 无点号主机名补 http + /mcp；含点号的公网裸域名补 https + /mcp；失败回可读文案。
 */
describe('parseMcpAddress', () => {
  it('fullUrl_http_noPath_appendsMcp', () => {
    expect(parseMcpAddress('http://localhost:8789')).toEqual({
      ok: true,
      endpointUrl: 'http://localhost:8789/mcp',
      logsUrl: 'http://localhost:8789/admin/logs',
    })
  })

  it('fullUrl_https_noPath_appendsMcp', () => {
    expect(parseMcpAddress('https://mcp.example.com')).toEqual({
      ok: true,
      endpointUrl: 'https://mcp.example.com/mcp',
      logsUrl: 'https://mcp.example.com/admin/logs',
    })
  })

  it('fullUrl_withPath_keptAsIs', () => {
    expect(parseMcpAddress('http://host.example.com/base/path')).toEqual({
      ok: true,
      endpointUrl: 'http://host.example.com/base/path',
      logsUrl: 'http://host.example.com/admin/logs',
    })
  })

  it('fullUrl_trailingRoot_appendsMcp', () => {
    expect(parseMcpAddress('http://192.168.1.10:8788/')).toEqual({
      ok: true,
      endpointUrl: 'http://192.168.1.10:8788/mcp',
      logsUrl: 'http://192.168.1.10:8788/admin/logs',
    })
  })

  it('fullUrl_queryOnly_appendsMcpKeepingQuery', () => {
    expect(parseMcpAddress('http://localhost:8789?x=1')).toEqual({
      ok: true,
      endpointUrl: 'http://localhost:8789/mcp?x=1',
      logsUrl: 'http://localhost:8789/admin/logs',
    })
  })

  it('fullUrl_queryOnlyTrailingRoot_appendsMcpKeepingQuery', () => {
    expect(parseMcpAddress('http://192.168.1.10:8788/?x=1&y=2')).toEqual({
      ok: true,
      endpointUrl: 'http://192.168.1.10:8788/mcp?x=1&y=2',
      logsUrl: 'http://192.168.1.10:8788/admin/logs',
    })
  })

  it('bareLocalhostWithPort_http', () => {
    expect(parseMcpAddress('localhost:8789')).toEqual({
      ok: true,
      endpointUrl: 'http://localhost:8789/mcp',
      logsUrl: 'http://localhost:8789/admin/logs',
    })
  })

  it('bareIpWithPort_http', () => {
    expect(parseMcpAddress('192.168.1.10:8788')).toEqual({
      ok: true,
      endpointUrl: 'http://192.168.1.10:8788/mcp',
      logsUrl: 'http://192.168.1.10:8788/admin/logs',
    })
  })

  it('bareIpWithoutPort_http', () => {
    expect(parseMcpAddress('192.168.1.10')).toEqual({
      ok: true,
      endpointUrl: 'http://192.168.1.10/mcp',
      logsUrl: 'http://192.168.1.10/admin/logs',
    })
  })

  it('bareHostWithoutDot_http', () => {
    expect(parseMcpAddress('mydevbox')).toEqual({
      ok: true,
      endpointUrl: 'http://mydevbox/mcp',
      logsUrl: 'http://mydevbox/admin/logs',
    })
  })

  it('barePublicDomain_https', () => {
    expect(parseMcpAddress('mcp.example.com')).toEqual({
      ok: true,
      endpointUrl: 'https://mcp.example.com/mcp',
      logsUrl: 'https://mcp.example.com/admin/logs',
    })
  })

  it('barePublicDomainWithPort_https', () => {
    expect(parseMcpAddress('mcp.example.com:8443')).toEqual({
      ok: true,
      endpointUrl: 'https://mcp.example.com:8443/mcp',
      logsUrl: 'https://mcp.example.com:8443/admin/logs',
    })
  })

  it('bracketedIpv6Loopback_treatedAsLocal_http', () => {
    expect(parseMcpAddress('[::1]:8789')).toEqual({
      ok: true,
      endpointUrl: 'http://[::1]:8789/mcp',
      logsUrl: 'http://[::1]:8789/admin/logs',
    })
  })

  it('mixedCaseSchemeAndHost_normalized', () => {
    expect(parseMcpAddress('HTTP://LocalHost:8789')).toEqual({
      ok: true,
      endpointUrl: 'http://localhost:8789/mcp',
      logsUrl: 'http://localhost:8789/admin/logs',
    })
  })

  it('trimsSurroundingWhitespace', () => {
    expect(parseMcpAddress('  localhost:8789  ').ok).toBe(true)
  })

  it('emptyInput_fails', () => {
    const result = parseMcpAddress('   ')
    expect(result.ok).toBe(false)
    if (!result.ok) {
      expect(result.errorText).toBe(MESSAGES.mcp.addressEmpty)
    }
  })

  it('unsupportedScheme_fails', () => {
    const result = parseMcpAddress('ftp://example.com')
    expect(result.ok).toBe(false)
    if (!result.ok) {
      expect(result.errorText).toBe(MESSAGES.mcp.addressInvalid)
    }
  })

  it('malformedFullUrl_fails', () => {
    const result = parseMcpAddress('http://')
    expect(result.ok).toBe(false)
    if (!result.ok) {
      expect(result.errorText).toBe(MESSAGES.mcp.addressInvalid)
    }
  })

  it('bareFormWithSpaces_fails', () => {
    const result = parseMcpAddress('my host:8789')
    expect(result.ok).toBe(false)
    if (!result.ok) {
      expect(result.errorText).toBe(MESSAGES.mcp.addressInvalid)
    }
  })

  it('bareFormPortOutOfRange_fails', () => {
    const result = parseMcpAddress('localhost:99999')
    expect(result.ok).toBe(false)
    if (!result.ok) {
      expect(result.errorText).toBe(MESSAGES.mcp.addressInvalid)
    }
  })

  it('bareFormPortNotNumeric_fails', () => {
    const result = parseMcpAddress('localhost:ab')
    expect(result.ok).toBe(false)
    if (!result.ok) {
      expect(result.errorText).toBe(MESSAGES.mcp.addressInvalid)
    }
  })
})

import { describe, expect, it } from 'vitest'
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useLocation } from 'react-router'
import { renderWithProviders } from '@/test/utils'
import NotFoundPage from './NotFoundPage'

function LocationProbe() {
  const location = useLocation()
  return <div data-testid="location-probe">{location.pathname}</div>
}

describe('NotFoundPage', () => {
  it('backButton_navigatesToOverview', async () => {
    const user = userEvent.setup()
    renderWithProviders(<><NotFoundPage /><LocationProbe /></>, { initialEntries: ['/missing'] })
    expect(screen.getByText('404')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '返回总览' }))
    expect(screen.getByTestId('location-probe')).toHaveTextContent('/')
  })
})

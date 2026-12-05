import { RouterProvider } from 'react-router'
import { AppProviders } from './app/providers'
import { router } from './router'

/** 应用入口组合：Provider 与路由。 */
export default function App() {
  return (
    <AppProviders>
      <RouterProvider router={router} />
    </AppProviders>
  )
}

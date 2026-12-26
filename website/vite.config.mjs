import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

export const productionBase = '/hoverlet/'

export default defineConfig(({ mode }) => ({
  base: mode === 'production' ? productionBase : '/',
  plugins: [react()],
}))

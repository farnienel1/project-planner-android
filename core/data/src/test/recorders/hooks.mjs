import { registerHooks } from 'node:module'
import { existsSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
registerHooks({
  resolve(spec, ctx, next) {
    if (spec.startsWith('.') && ctx.parentURL) {
      const u = new URL(spec, ctx.parentURL)
      for (const ext of ['.ts', '/index.ts', '.json']) if (existsSync(fileURLToPath(u) + ext)) return next(u.href + ext, ctx)
    }
    if (spec.startsWith('@/')) return next(new URL('file://' + process.env.WEB + '/' + spec.slice(2) + '.ts').href, ctx)
    return next(spec, ctx)
  },
})

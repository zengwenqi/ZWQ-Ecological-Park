import { sessionStore } from '@/utils/storage'

const REFRESH_TOKEN_KEY = 'rt'

let accessToken: string | null = null
let expiresAt = 0

export interface SessionTokens {
  accessToken?: string
  refreshToken?: string
  expiresIn?: number
}

export function getAccessToken(): string | null {
  return accessToken
}

export function getExpiresAt(): number {
  return expiresAt
}

export function getRefreshToken(): string | null {
  return sessionStore.get(REFRESH_TOKEN_KEY)
}

export function setSession(tokens: SessionTokens): void {
  if (tokens.accessToken) {
    accessToken = tokens.accessToken
    expiresAt = tokens.expiresIn ? Date.now() + tokens.expiresIn * 1000 : 0
  }
  if (tokens.refreshToken) {
    sessionStore.set(REFRESH_TOKEN_KEY, tokens.refreshToken)
  }
}

export function clearSession(): void {
  accessToken = null
  expiresAt = 0
  sessionStore.remove(REFRESH_TOKEN_KEY)
}

export function hasSession(): boolean {
  return Boolean(accessToken || getRefreshToken())
}

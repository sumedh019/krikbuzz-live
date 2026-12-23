import { createContext, useContext, useState, type ReactNode } from 'react'
import type { Session } from './api'

type AuthState = {
  session: Session | null
  signIn: (session: Session) => void
  logout: () => void
}

const AuthContext = createContext<AuthState | null>(null)

export function AuthProvider({ children }: { children: ReactNode }) {
  const [session, setSession] = useState<Session | null>(null)
  return (
    <AuthContext.Provider value={{ session, signIn: setSession, logout: () => setSession(null) }}>
      {children}
    </AuthContext.Provider>
  )
}

export function useAuth() {
  const auth = useContext(AuthContext)
  if (!auth) throw new Error('AuthProvider is required')
  return auth
}

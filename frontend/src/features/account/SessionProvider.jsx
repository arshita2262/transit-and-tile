import { useEffect, useRef, useState } from 'react';
import { SessionContext } from './SessionContext';
import { bootstrapSession, loginAccount, logoutAccount } from '../../services/api';

export default function SessionProvider({ children }) {
  const [state, setState] = useState({ actor: null, guestReference: null, scopeVersion: 0, ready: false, error: '' });
  const channel = useRef(null);

  function reconcile(session) {
    setState((prior) => {
      const changed = prior.ready && (prior.actor?.id !== session.actor?.id || prior.guestReference !== session.guestReference);
      return { ...session, scopeVersion: prior.scopeVersion + (changed ? 1 : 0), ready: true, error: '' };
    });
  }

  useEffect(() => {
    let current = true;
    let requestNumber = 0;
    function recheck() {
      const requested = ++requestNumber;
      bootstrapSession().then((session) => {
        if (current && requested === requestNumber) reconcile(session);
      }).catch(() => {
        if (current && requested === requestNumber) {
          setState((prior) => ({
            actor: null, guestReference: null, scopeVersion: prior.scopeVersion + 1, ready: true,
            error: 'Could not check your session.',
          }));
        }
      });
    }
    recheck();
    channel.current = typeof BroadcastChannel === 'function' ? new BroadcastChannel('transit-session-change') : null;
    if (channel.current) channel.current.onmessage = recheck;
    window.addEventListener('focus', recheck);
    window.addEventListener('pageshow', recheck);
    window.addEventListener('transit-session-check', recheck);
    return () => {
      current = false;
      channel.current?.close();
      channel.current = null;
      window.removeEventListener('focus', recheck);
      window.removeEventListener('pageshow', recheck);
      window.removeEventListener('transit-session-check', recheck);
    };
  }, []);

  async function signIn(payload) {
    await loginAccount(payload);
    const next = await bootstrapSession();
    reconcile(next);
    channel.current?.postMessage('refresh');
    return next.actor;
  }
  async function signOut() {
    await logoutAccount();
    setState((prior) => ({
      actor: null, guestReference: null, scopeVersion: prior.scopeVersion + 1, ready: false, error: '',
    }));
    channel.current?.postMessage('refresh');
    // Logout has already completed. A bootstrap error cannot restore the old account.
    try { reconcile(await bootstrapSession()); }
    catch { setState((prior) => ({ ...prior, ready: true, error: 'Could not start a new guest session.' })); }
  }
  function noteGuest(reference) {
    setState((prior) => ({ ...prior, guestReference: reference }));
  }
  function updateActor(actor) {
    setState((prior) => ({ ...prior, actor }));
  }

  return <SessionContext.Provider value={{ ...state, signIn, signOut, noteGuest, updateActor }}>
    {children}
  </SessionContext.Provider>;
}

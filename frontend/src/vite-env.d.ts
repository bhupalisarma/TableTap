/// <reference types="vite/client" />

interface ImportMetaEnv {
  /**
   * The WebSocket (STOMP) endpoint on the backend, e.g. wss://tabletap-api.onrender.com/ws. Empty: the page's
   * own origin (development, through the Vite proxy). The API itself is always same-origin (DR-052).
   */
  readonly VITE_WS_URL?: string;
}

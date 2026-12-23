/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** The API origin, e.g. https://api.example.com. Empty: same origin (development, through the Vite proxy). */
  readonly VITE_API_URL?: string;
}

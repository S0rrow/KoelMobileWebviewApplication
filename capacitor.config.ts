import 'dotenv/config';
import type { CapacitorConfig } from '@capacitor/cli';

const koelUrl = process.env.KOEL_URL;

if (!koelUrl) {
  throw new Error('KOEL_URL is required. Define it in .env.');
}

const config: CapacitorConfig = {
  appId: 'dev.lored.koelwebview',
  appName: 'Koel',
  webDir: 'dist',
  server: {
    url: koelUrl,
    cleartext: koelUrl.startsWith('http://'),
    androidScheme: 'http'
  },
  android: {
    allowMixedContent: true,
    captureInput: true,
    webContentsDebuggingEnabled: true
  },
  plugins: {
    App: {
      launchAutoHide: true
    }
  }
};

export default config;
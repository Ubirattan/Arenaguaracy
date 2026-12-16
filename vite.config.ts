import { defineConfig, loadEnv } from "vite";
import react from "@vitejs/plugin-react";
import { VitePWA } from "vite-plugin-pwa";
import path from "node:path";

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), "VITE_");
  const replayOnly = env.VITE_APP_MODE === "replay";
  const appName = replayOnly ? "Arena Replay" : "Arena Guaracy";
  const appDescription = replayOnly
    ? "Arena Replay — os lances da quadra da Arena Guaracy"
    : "Gestão da escola de futebol Arena Guaracy";
  return {
  resolve: { alias: { "@": path.resolve(__dirname, "src") } },
  plugins: [
    react(),
    {
      name: "app-name-html",
      transformIndexHtml: (html: string) =>
        html.replaceAll("Gestão da escola de futebol Arena Guaracy", appDescription).replaceAll("Arena Guaracy", appName),
    },
    VitePWA({
      registerType: "autoUpdate",
      includeAssets: ["favicon.svg", "apple-touch-icon.png"],
      manifest: {
        name: appName,
        short_name: appName,
        description: appDescription,
        lang: "pt-BR",
        theme_color: "#0B2545",
        background_color: "#0B2545",
        display: "standalone",
        orientation: "portrait",
        start_url: "/",
        icons: [
          { src: "pwa-192.png", sizes: "192x192", type: "image/png" },
          { src: "pwa-512.png", sizes: "512x512", type: "image/png" },
          { src: "pwa-512.png", sizes: "512x512", type: "image/png", purpose: "maskable" },
        ],
      },
      workbox: {
        // A página (index.html) é sempre buscada na rede primeiro, para que mudanças
        // feitas no servidor (ex.: selo do Netlify) apareçam na hora. Sem internet,
        // usa a última cópia. Dados pessoais NÃO são guardados em cache.
        navigateFallback: null,
        globIgnores: ["**/index.html"],
        runtimeCaching: [
          {
            urlPattern: ({ request }) => request.mode === "navigate",
            handler: "NetworkFirst",
            options: { cacheName: "paginas", networkTimeoutSeconds: 4 },
          },
        ],
      },
    }),
  ],
};
});

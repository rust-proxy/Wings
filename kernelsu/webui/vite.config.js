import { fileURLToPath } from "node:url";
import tailwindcss from "@tailwindcss/vite";
import { defineConfig } from "vite";
import { svelte } from "@sveltejs/vite-plugin-svelte";

export default defineConfig({
  base: "./",
  resolve: { alias: { $lib: fileURLToPath(new URL("./lib", import.meta.url)) } },
  plugins: [tailwindcss(), svelte()],
  build: { target: "es2020", modulePreload: false },
});

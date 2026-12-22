import {defineConfig} from 'vite';
export default defineConfig({base:'./',build:{outDir:'../assets/ui',emptyOutDir:true,target:'chrome90',modulePreload:false}});

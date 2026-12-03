// Copia as bibliotecas usadas pela página para www/vendor (o app funciona sem depender de CDN).
import { cpSync, mkdirSync, rmSync } from 'node:fs';
const v = 'www/vendor';
rmSync(v, { recursive: true, force: true });
mkdirSync(`${v}/three/addons`, { recursive: true });
cpSync('node_modules/three/build/three.module.js', `${v}/three/three.module.js`);
cpSync('node_modules/three/examples/jsm/postprocessing', `${v}/three/addons/postprocessing`, { recursive: true });
cpSync('node_modules/three/examples/jsm/shaders', `${v}/three/addons/shaders`, { recursive: true });
cpSync('node_modules/@capacitor/core/dist/index.js', `${v}/capacitor-core.js`);
console.log('vendor ok');

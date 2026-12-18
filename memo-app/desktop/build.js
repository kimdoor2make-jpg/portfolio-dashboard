// src/ 의 세 파일을 한 파일(malmemo.html)로 합친다.   실행: node desktop/build.js
const fs = require('fs');
const path = require('path');
const src = (name) => fs.readFileSync(path.join(__dirname, 'src', name), 'utf8');
const html = src('index.html')
  .replace('/*__ENGINE__*/', () => src('engine.js'))
  .replace('/*__APP__*/', () => src('app.js'));
fs.writeFileSync(path.join(__dirname, 'malmemo.html'), html);
console.log(`malmemo.html ${(html.length / 1024).toFixed(0)}KB`);

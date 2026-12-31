#!/usr/bin/env node
// Single geometry source for Android adaptive layers, legacy bitmaps and previews.
const fs = require('fs');
const path = require('path');
const sharp = require('sharp');
const root = path.resolve(__dirname, '..');
const res = path.join(root, 'android-app/app/src/main/res');
const out = path.join(root, 'docs/assets/icon');
// The beam and noteheads share a 128-unit canvas across all launcher masks.
const notes = [
  'M48 90.45V34.7125Q48 31.3125 51.4 30.4625L97.1 19.0375Q100.5 18.1875 100.5 21.5875V78.95H94V28.2125Q94 26.8125 92.6 27.1625L55.9 36.3375Q54.5 36.6875 54.5 38.0875V90.45Z',
  'M54.5 90.45C54.5 95.8545 47.5604 102.7205 39 105.7857C30.4396 108.8509 23.5 106.9545 23.5 101.55C23.5 96.1455 30.4396 89.2795 39 86.2143C47.5604 83.1491 54.5 85.0455 54.5 90.45Z',
  'M100.5 78.95C100.5 84.3545 93.5604 91.2205 85 94.2857C76.4396 97.3509 69.5 95.4545 69.5 90.05C69.5 84.6455 76.4396 77.7795 85 74.7143C93.5604 71.6491 100.5 73.5455 100.5 78.95Z',
];
const palette = { background: '#FFFFFF', notes: '#000000' };
const adaptiveScale = 0.935;

function write(file, content) { fs.mkdirSync(path.dirname(file), { recursive: true }); fs.writeFileSync(file, content); }

// The visible 72dp of a 108dp adaptive layer maps to the central 128 of 192 units.
// Extend the background into the inset and keep both foregrounds inside round masks.
function layer(data, color, scale = 1) {
  return `<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp" android:height="108dp" android:viewportWidth="192" android:viewportHeight="192">
    <group android:translateX="32" android:translateY="32" android:pivotX="64" android:pivotY="64"
        android:scaleX="${scale}" android:scaleY="${scale}">
        <path android:pathData="${data}" android:fillColor="${color}" />
    </group>
</vector>\n`;
}

const foreground = layer(notes.join(' '), palette.notes, adaptiveScale);
// Android applies the launcher theme to the alpha mask on API 33+.
const monochrome = foreground;
const background = layer('M-32,-32H160V160H-32Z', palette.background);
write(path.join(res,'drawable-v26/ic_launcher_foreground.xml'),foreground);
write(path.join(res,'drawable-v26/ic_launcher_background.xml'),background);
write(path.join(res,'drawable-v33/ic_launcher_monochrome.xml'),monochrome);
const adaptive = mono => `<?xml version="1.0" encoding="utf-8"?>\n<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n    <background android:drawable="@drawable/ic_launcher_background" />\n    <foreground android:drawable="@drawable/ic_launcher_foreground" />${mono ? '\n    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />' : ''}\n</adaptive-icon>\n`;
write(path.join(res,'mipmap-anydpi-v26/ic_launcher.xml'),adaptive(false));
write(path.join(res,'mipmap-anydpi-v33/ic_launcher.xml'),adaptive(true));
// On API 26+ the launcher applies its own mask, including when it requests roundIcon.
write(path.join(res, 'values-anydpi-v26/ic_launcher_round.xml'), `<resources>
    <item type="mipmap" name="ic_launcher_round">@mipmap/ic_launcher</item>
</resources>\n`);

function mark(adaptive) {
  const paths = notes.map(d => `<path fill="${palette.notes}" d="${d}"/>`).join('');
  if (!adaptive) return paths;
  return `<g transform="translate(64 64) scale(${adaptiveScale}) translate(-64 -64)">${paths}</g>`;
}

function svg(mask='rounded', mono=false, size=1024) {
  const radius = mask === 'circle' ? 64 : 31;
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 128 128" width="${size}" height="${size}" role="img" aria-label="Cruise Tune"><rect width="128" height="128" rx="${radius}" fill="${palette.background}"/>${mark(mono || mask === 'circle')}</svg>`;
}

async function main() {
  fs.mkdirSync(out,{recursive:true});
  write(path.join(out,'cruise-tune-icon.svg'),svg());
  write(path.join(out,'adaptive-foreground.svg'),`<svg xmlns="http://www.w3.org/2000/svg" width="1080" height="1080" viewBox="-32 -32 192 192">${mark(true)}</svg>`);
  for (const [density, size] of Object.entries({mdpi:48,hdpi:72,xhdpi:96,xxhdpi:144,xxxhdpi:192})) {
    const dir = path.join(res, `mipmap-${density}`);
    fs.mkdirSync(dir, {recursive:true});
    await sharp(Buffer.from(svg('rounded', false, size))).png().toFile(path.join(dir, 'ic_launcher.png'));
    await sharp(Buffer.from(svg('circle', false, size))).png().toFile(path.join(dir, 'ic_launcher_round.png'));
  }
  for (const [name, mask, mono] of [['cruise-tune-icon','rounded',false],['circle','circle',false],['monochrome','rounded',true]]) {
    await sharp(Buffer.from(svg(mask,mono))).png().toFile(path.join(out,`${name}.png`));
  }
  // Contact sheet is a presentation artifact, never included in the application.
  const tile = async (mask, mono, size) => sharp(Buffer.from(svg(mask,mono,size))).png().toBuffer();
  const label=(text,x,y,size=18,color='#505050')=>`<text x="${x}" y="${y}" font-family="Arial, sans-serif" font-size="${size}" fill="${color}">${text}</text>`;
  const board=`<svg xmlns="http://www.w3.org/2000/svg" width="1280" height="780"><rect width="1280" height="780" fill="#EAEAEA"/>${label('CRUISE TUNE',68,69,18,'#474747')}${label('Black on White',68,114,32,'#101010')}<line x1="68" y1="150" x2="1212" y2="150" stroke="#CDCDCD"/>${label('PRIMARY',68,686,15)}${label('CIRCULAR MASK',665,425,14)}${label('MONOCHROME',940,425,14)}${label('48 PX',665,647,14)}${label('72 PX',800,647,14)}${label('96 PX',957,647,14)}${label('Cruise Tune  /  Launcher icon',921,735,15)}</svg>`;
  await sharp(Buffer.from(board)).composite([
    {input:await tile('rounded',false,440),left:68,top:202},
    {input:await tile('circle',false,176),left:665,top:208},
    {input:await tile('rounded',true,176),left:940,top:208},
    {input:await tile('rounded',false,48),left:665,top:537},
    {input:await tile('rounded',false,72),left:800,top:525},
    {input:await tile('rounded',false,96),left:957,top:513}
  ]).png().toFile(path.join(out,'icon-presentation.png'));
  console.log('Generated adaptive layers, API 23–25 density bitmaps, monochrome layer and PNG/SVG previews.');
}
main().catch(e=>{console.error(e);process.exitCode=1;});

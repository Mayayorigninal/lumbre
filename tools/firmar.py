"""Firma en local los APK sin firmar.
CLAVE=<archivo .p12 o .jks> PASS=<contraseña> python tools/firmar.py <carpeta con los APK> <carpeta de salida>
La contraseña va por el entorno para que no quede en el historial. Usa JAVA_HOME y ANDROID_HOME."""
import os, pathlib, re, subprocess, sys, tempfile

src, out = map(pathlib.Path, sys.argv[1:3])
bt = sorted((pathlib.Path(os.environ['ANDROID_HOME']) / 'build-tools').iterdir())[-1]
version = re.search(r'versionName = "(.+?)"', (pathlib.Path(__file__).parent.parent / 'android/app/build.gradle.kts').read_text('utf8'))[1]
signer = [str(pathlib.Path(os.environ['JAVA_HOME']) / 'bin/java'), '-jar', str(bt / 'lib/apksigner.jar')]
out.mkdir(parents=True, exist_ok=True)
with tempfile.TemporaryDirectory() as t:
    for abi in ('arm64-v8a', 'armeabi-v7a'):
        a, b = pathlib.Path(t) / f'{abi}.apk', out / f'Lumbre-{version}-{abi}.apk'
        subprocess.run([str(bt / 'zipalign'), '-f', '-p', '4', str(next(src.glob(f'*{abi}*.apk'))), str(a)], check=True)
        subprocess.run([*signer, 'sign', '--v4-signing-enabled', 'false', '--ks', os.environ['CLAVE'], '--ks-pass', 'env:PASS', '--out', str(b), str(a)], check=True)
        print(b.name, *re.findall(r'SHA-256 digest: (\w+)', subprocess.run([*signer, 'verify', '--print-certs', str(b)], check=True, capture_output=True, text=True).stdout)[:1])

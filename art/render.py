"""Renders the manager's banner (banner.svg) to banner-320x180.png with headless Chrome, as Andito's art does.

The release workflow attaches the PNG to every release and names it in esteemworks-app.json, so the catalog and the
manager show it. The runner has no tool to render SVG, so the PNG is kept in the repository.

    python art/render.py
"""
import pathlib
import subprocess
import tempfile

CHROME = 'C:/Program Files/Google/Chrome/Application/chrome.exe'
HERE = pathlib.Path(__file__).resolve().parent


def main():
    svg = (HERE / 'banner.svg').read_text(encoding='utf-8')
    page = ('<!doctype html><html><head><style>html,body{margin:0;padding:0;background:#16151A;overflow:hidden}'
            'svg{display:block}</style></head><body>' + svg + '</body></html>')
    with tempfile.TemporaryDirectory() as tmp:
        path = pathlib.Path(tmp) / 'banner.html'
        path.write_text(page, encoding='utf-8')
        out = HERE / 'banner-320x180.png'
        subprocess.run([CHROME, '--headless=new', '--disable-gpu', '--hide-scrollbars', '--force-device-scale-factor=1',
                        '--window-size=320,180', f'--screenshot={out}', path.as_uri()],
                       check=True, capture_output=True, timeout=60)
    print(out)


if __name__ == '__main__':
    main()

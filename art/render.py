"""Renders the manager's art with headless Chrome, as Andito's art does.

- banner.svg to banner-320x180.png: the release workflow attaches it to every release and names it in
  esteemworks-app.json, so the catalog and the manager show it. The runner has no tool to render SVG, so the PNG is
  kept in the repository
- icon.svg to icon-2048.png: the adaptive icon with both layers, unmasked, for every use beyond the TV (STANDARD,
  "Graphics at every size")

    python art/render.py
"""
import pathlib
import re
import subprocess
import tempfile

CHROME = 'C:/Program Files/Google/Chrome/Application/chrome.exe'
HERE = pathlib.Path(__file__).resolve().parent


def render(source, out, width, height, background):
    svg = (HERE / source).read_text(encoding='utf-8')
    # Drawn at the target size from the vector, never scaled up from a small picture.
    svg = re.sub(r'<svg([^>]*?) width="[^"]*" height="[^"]*"', rf'<svg\1 width="{width}" height="{height}"', svg, 1)
    page = ('<!doctype html><html><head><style>html,body{margin:0;padding:0;background:' + background +
            ';overflow:hidden}svg{display:block}</style></head><body>' + svg + '</body></html>')
    with tempfile.TemporaryDirectory() as tmp:
        path = pathlib.Path(tmp) / 'art.html'
        path.write_text(page, encoding='utf-8')
        target = HERE / out
        subprocess.run([CHROME, '--headless=new', '--disable-gpu', '--hide-scrollbars', '--force-device-scale-factor=1',
                        f'--user-data-dir={pathlib.Path(tmp) / "profile"}', f'--window-size={width},{height}',
                        f'--screenshot={target}', path.as_uri()],
                       check=True, capture_output=True, timeout=60)
    print(target)


def main():
    render('banner.svg', 'banner-320x180.png', 320, 180, '#16151A')
    render('icon.svg', 'icon-2048.png', 2048, 2048, '#16151A')


if __name__ == '__main__':
    main()

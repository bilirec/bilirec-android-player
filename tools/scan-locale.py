from pathlib import Path
import re
import sys
from html.parser import HTMLParser

keep = set('shell player online online-download parsers event-actions overlay avatars emotes translation translation-settings save-location fonts fullscreen-levels'.split())
literal = re.compile(r"""'(?:[^'\\\n]|\\.)*'|"(?:[^"\\\n]|\\.)*"|`(?:[^`\\]|\\.)*`""")
han = re.compile(r'[\u3400-\u9fff]')
base = Path(sys.argv[1])
class Html(HTMLParser):
    collected = []
    def handle_data(self, text):
        self.collected.append(text.strip())
    def handle_starttag(self, tag, attrs):
        self.collected.extend(v for k,v in attrs if v and k in {'title','aria-label','placeholder','alt','label'})
for f in sorted(base.iterdir()):
    if f.name == 'index.html':
        p = Html()
        p.feed(f.read_text(encoding='utf-8'))
        ss = p.collected
    elif f.stem in keep and f.suffix == '.js':
        ss = [s[1:-1] for s in literal.findall(f.read_text(encoding='utf-8'))]
    elif base.name == 'localplayer' and f.suffix == '.java':
        ss = [s[1:-1] for s in re.findall(r'"(?:[^"\\\n]|\\.)*"',f.read_text(encoding='utf-8'))]
    else:
        continue
    texts = list(dict.fromkeys(s for s in ss if han.search(s)))
    if texts:
        print(f.name, len(texts))
        for s in texts:
            print(s.replace('\n','\\n'))

#!/usr/bin/env python3
"""Sign phone ciphertext and publish only its envelope into main.
No plaintext alarm payload, private key or phone public key is an input or output.
"""
import base64,json,os,sys,urllib.request,urllib.error
from pathlib import Path
from sign_ciphertext import sign_ciphertext
API='https://api.github.com/repos/irvan-putra/kokok'
BRANCH='main'
FILE='feed/feed.json'
IDENTITY={'name':'irvan-putra','email':'irvan.putra@gmail.com'}

def main():
    # Values passed in env, never interpolated as shell code or printed.
    enc=os.environ['KOKOK_PHONE_CIPHERTEXT']
    pub=json.loads(Path('tools/publisher-public.json').read_text())
    envelope=sign_ciphertext(enc,os.environ['KOKOK_FEED_SIGNING_KEY_B64'],pub)
    data=json.dumps(envelope,separators=(',',':'))+'\n'
    headers={'Authorization':'Bearer '+os.environ['GH_TOKEN'],'User-Agent':'kokok-feed-publisher','Accept':'application/vnd.github+json'}
    def api(path,body=None,method=None):
        req=urllib.request.Request(API+path,headers=headers,data=json.dumps(body).encode() if body is not None else None,method=method)
        with urllib.request.urlopen(req) as r:return json.load(r)
    # The feed lives on main beside the app source. Read the current blob so the
    # write stays compare-and-swap: a concurrent revision must fail rather than
    # overwrite an unexpected publisher update.
    try:
        current=api('/contents/'+FILE+'?ref='+BRANCH)
        sha=current['sha']
    except urllib.error.HTTPError as e:
        if e.code!=404:raise
        sha=None
    update={'message':'Update encrypted alarm feed' if sha else 'Publish encrypted alarm feed','branch':BRANCH,'content':base64.b64encode(data.encode()).decode(),'author':IDENTITY,'committer':IDENTITY}
    if sha:update['sha']=sha
    api('/contents/'+FILE,update,'PUT')
    latest=api('/contents/'+FILE+'?ref='+BRANCH)
    if base64.b64decode(latest['content']).decode()!=data:raise ValueError('published readback differs')
    print('Encrypted envelope published to main and API readback verified. CDN propagation and phone application remain unverified.')
    print('Feed URL:',latest['download_url'])
    print('Commit file:',latest['html_url'])

if __name__=='__main__':
    try:main()
    except Exception:
        sys.stderr.write('publisher failed; inspect metadata separately, no input or secret details logged\n');sys.exit(1)

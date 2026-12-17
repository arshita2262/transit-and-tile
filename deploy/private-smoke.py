#!/usr/bin/env python3
"""Local-only TLS smoke. Uses no internet, never follows an external redirect."""
import argparse, json, ssl, urllib.request, urllib.error
from urllib.parse import urlsplit
def local_url(s):
    u=urlsplit(s)
    if u.scheme!='https' or u.hostname not in ('localhost','127.0.0.1') or u.username or u.password: raise ValueError('Loopback HTTPS only')
    return s.rstrip('/')
class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self,*args): return None
def main():
    p=argparse.ArgumentParser();p.add_argument('url',type=local_url);p.add_argument('--ca',required=True);a=p.parse_args()
    opener=urllib.request.build_opener(urllib.request.ProxyHandler({}),urllib.request.HTTPSHandler(context=ssl.create_default_context(cafile=a.ca)),NoRedirect)
    def read(path):
        try:r=opener.open(a.url+path,timeout=8)
        except urllib.error.HTTPError as e:r=e
        with r:return r.status,r.headers,r.read()
    for path in ['/','/my-bookings','/admin','/sandbox-checkout']:
        status,h,page=read(path);assert status==200 and b'id="root"' in page and 'no-store' in h['Cache-Control'],path
    import re
    file=re.search(rb'src="(/assets/[^"]+\.js)"',page).group(1).decode()
    status,h,_=read(file);assert status==200 and 'immutable' in h['Cache-Control'],file
    for path in ['/internal/live','/internal/ready','/internal/api-reference','/internal/metrics']:
        assert read(path)[0]==404,path
    status,h,session=read('/api/v1/session');assert status==200 and 'no-store' in h['Cache-Control']
    assert json.loads(session)['actor'] is None and h.get('X-Request-Id')
    print('PASS: four deep links, immutable bundle, private no-store session, restricted operations')
if __name__=='__main__':main()

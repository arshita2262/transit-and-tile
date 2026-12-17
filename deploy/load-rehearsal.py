#!/usr/bin/env python3
"""Repeatable finite benchmark of a synthetic, loopback-only staging fixture, never a public host."""
import argparse, collections, concurrent.futures, datetime, http.client, json, math, ssl, statistics, threading, time, urllib.parse, uuid
def percentile(sample,p):
    if not sample:return None
    return round(sorted(sample)[max(0,math.ceil(len(sample)*p)-1)],1)
def main():
    cfg=argparse.ArgumentParser();cfg.add_argument('--port',type=int,default=8443);cfg.add_argument('--ca',required=True)
    cfg.add_argument('--seconds',type=int,default=900,choices=range(10,901),metavar='10..900')
    cfg.add_argument('--workers',type=int,default=50,choices=range(1,51),metavar='1..50')
    cfg.add_argument('--warmup',type=int,default=25,choices=range(0,61),metavar='0..60')
    cfg.add_argument('--think',type=float,default=0.75);a=cfg.parse_args()
    if not .25<=a.think<=10:cfg.error('Use a bounded think time (0.25 to 10 seconds).')
    ctx=ssl.create_default_context(cafile=a.ca);dates=[datetime.date.today()+datetime.timedelta(days=i) for i in (12,14)]
    query=urllib.parse.urlencode({'checkIn':dates[0],'checkOut':dates[1],'guests':1})
    start=time.monotonic();warm=start+a.warmup;end=warm+a.seconds;lock=threading.Lock();samples=collections.defaultdict(list);counts=collections.Counter()
    def worker(index):
        con=http.client.HTTPSConnection('localhost',a.port,context=ctx,timeout=8)
        def request(method,path,payload=None,headers=None):
            h={'Content-Type':'application/json',**(headers or {})};con.request(method,path,body=json.dumps(payload) if payload is not None else None,headers=h)
            r=con.getresponse();return r.status,r.headers,r.read()
        it=0;request('GET','/api/v1/sandbox-payments/mode')
        while time.monotonic()<end:
            t=time.monotonic();kind='search' if (it+index)%2==0 else 'availability'
            # Two normal guest purchase attempts/minute across two designated workers; do not bypass limiters.
            if index<2 and it%25==0:kind='booking'
            try:
                if kind=='booking':
                    s,h,b=request('GET','/api/v1/session');cookie=h.get('Set-Cookie','').split(';')[0];csrf=json.loads(b)['csrfToken']
                    auth={'Cookie':cookie,'X-CSRF-TOKEN':csrf};cart={'roomTypeId':5001+index,'checkIn':str(dates[0]),'checkOut':str(dates[1]),'partySize':1}
                    s,h,b=request('POST','/api/v1/quotes',cart,auth)
                    if s==200:
                        quote=json.loads(b);payload={**cart,'customerName':'Fixture Traveller','email':'load@example.test','phone':'0000000000','quoteToken':quote['token'],'cancellationPolicyVersion':quote['terms']['policyVersion']}
                        t=time.monotonic();s,h,b=request('POST','/api/v1/bookings',payload,{**auth,'Idempotency-Key':str(uuid.uuid4())})
                elif kind=='search':s,h,b=request('GET','/api/v1/hotel-search?location=Zone%20'+str(10+index%12)+'&'+query)
                else:s,h,b=request('GET','/api/v1/rooms/'+str(5001+index)+'/availability?'+query)
                code=str(s)
            except (OSError,http.client.HTTPException,ValueError,KeyError):con.close();code='transport-error'
            elapsed=(time.monotonic()-t)*1000
            if t>=warm:
                with lock:
                    counts[kind+':'+code]+=1
                    if code.startswith('2'):samples[kind].append(elapsed)
            it+=1;time.sleep(a.think)
        con.close()
    with concurrent.futures.ThreadPoolExecutor(max_workers=a.workers) as pool:list(pool.map(worker,range(a.workers)))
    total=sum(counts.values());bad=sum(v for k,v in counts.items() if ':5' in k or k.endswith('transport-error'));status=dict(counts)
    summary={k:{'successes':len(s),'p50_ms':percentile(s,.5),'p95_ms':percentile(s,.95),'p99_ms':percentile(s,.99)} for k,s in samples.items()}
    gates=all(summary.get(k,{}).get('p95_ms',999999)<ms for k,ms in [('search',750),('availability',400),('booking',1500)]) and bool(total) and bad/total<.005
    unexpected=sum(v for k,v in counts.items() if not (k.split(':')[1].startswith('2') or k=='booking:409'))
    print(json.dumps({'workers':a.workers,'measured_seconds':a.seconds,'warmup_seconds':a.warmup,'think_seconds':a.think,'status_counts':status,'latency':summary,'server_or_transport_error_rate':bad/max(total,1),'unexpected_responses':unexpected,'latency_and_errors_met':bool(gates and unexpected==0)},indent=2))
    return 0 if gates and not unexpected else 1
if __name__=='__main__':raise SystemExit(main())

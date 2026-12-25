#!/usr/bin/env python3
"""Host SQLite/JSON only; not Android SQLite or ContentResolver timings."""
import json, sqlite3, statistics, time, math, sys
print("label,n,trial,wall_ms,decoded_rows",file=sys.stderr)
print("label,n,rounds,median_wall_ms,p95_wall_ms,decoded_rows")
for n in (1000,3600,10000):
    conn=sqlite3.connect(":memory:")
    conn.execute("CREATE TABLE catalog(id TEXT PRIMARY KEY,position INTEGER UNIQUE,item TEXT NOT NULL)")
    conn.executemany("INSERT INTO catalog VALUES(?,?,?)",((str(i),i,json.dumps({"n":f"IMG_{i}.JPG","d":"2026-12-25","m":[{"id":str(i),"n":f"IMG_{i}.JPG","f":"JPEG","b":4096}]}))for i in range(n)))
    def run(page):
        s=time.perf_counter()
        rows=conn.execute("SELECT position,id,item FROM catalog WHERE position>? ORDER BY position LIMIT ?",(-1,81)) if page else conn.execute("SELECT id,item FROM catalog ORDER BY position")
        data=[]
        for r in rows:
            if page and len(data)==80: break
            data.append(json.loads(r[-1]))
        return (time.perf_counter()-s)*1000,len(data)
    samples={False:[],True:[]};run(False);run(True)
    for i in range(11):
        for page in ((False,True)if i%2==0 else(True,False)):samples[page].append(run(page))
    for p,rs in samples.items():
        for i,(ms,rows) in enumerate(rs,1):print(f"{'keyset-first-page' if p else '0.3.2-all-rows'},{n},{i},{ms:.3f},{rows}",file=sys.stderr)
        vals=sorted(x[0]for x in rs)
        print(f"{'keyset-first-page' if p else '0.3.2-all-rows'},{n},{len(rs)},{statistics.median(vals):.3f},{vals[math.ceil(.95*len(vals))-1]:.3f},{rs[0][1]}")
    conn.close()

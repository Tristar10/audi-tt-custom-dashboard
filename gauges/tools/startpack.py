# start.ttp: "TTP1", count, then name[16], w, h, packed size (LE u32) and an LZ4 block, for each picture
import ctypes,struct,sys,os
a=sys.argv[1]; L=ctypes.CDLL("liblz4.so.1")
N=[("bg-ringa",460,460),("bg-ringb",460,460),("bg-classic",1440,540),("bg-sport",1440,540),("ly-pink",296,317),("ly-white",251,348),("ly-rail",699,57),("ly-stripl",676,189),("ly-stripr",675,189),("ly-panel",748,325),("ly-chibi",827,88),("ly-sport",550,460),
("in-sketch",1024,1024),("in-art",1024,724),("in-vs0",1024,724),("in-vs1",1024,724),("in-vsparts",1024,724),("in-sv0",1024,724),("in-sv1",1024,724),("in-svparts",1024,724)]
o=open(sys.argv[2],"wb"); o.write(b"TTP1"+struct.pack("<I",len(N)))
for n,w,h in N:
    d=open(f"{a}/{n}.rgba","rb").read(); assert len(d)==4*w*h,(n,len(d))
    b=ctypes.create_string_buffer(L.LZ4_compressBound(len(d))); c=L.LZ4_compress_HC(d,b,len(d),len(b),12); assert c>0
    t=ctypes.create_string_buffer(len(d)); assert L.LZ4_decompress_safe(b,t,c,len(d))==len(d) and t.raw==d
    o.write(n.encode().ljust(16,b"\0")+struct.pack("<III",w,h,c)+b.raw[:c]); print(n,len(d),c)
print("total",o.tell())

#!/usr/bin/env python3
"""Static APK audit extractor (no Java/Android SDK needed).
Parses: AndroidManifest (AXML), resources.arsc string pools, DEX headers
(string/type/class defs), ZIP inventory, assets, native libs, signing certs
(via openssl), and binary layout XML view tags.
Writes reports/data/*.json + .txt evidence files.
"""
import zipfile, struct, os, re, json, hashlib, subprocess, tempfile, collections, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "reports", "data")
os.makedirs(OUT, exist_ok=True)

def read_string_pool(data, off):
    ctype, hsize, csize = struct.unpack_from('<HHI', data, off)
    if ctype != 0x0001: raise ValueError(f"not string pool at {off}: {ctype:#x}")
    scount, stylecount, flags, sstart, ststart = struct.unpack_from('<IIIII', data, off+8)
    is_utf8 = bool(flags & 0x100)
    offsets = struct.unpack_from(f'<{scount}I', data, off+28)
    base = off + sstart
    out=[]
    for o in offsets:
        p = base+o
        try:
            if is_utf8:
                l=data[p]; p+=1
                if l & 0x80: l=((l&0x7f)<<8)|data[p]; p+=1
                l2=data[p]; p+=1
                if l2 & 0x80: l2=((l2&0x7f)<<8)|data[p]; p+=1
                s=data[p:p+l2].decode('utf-8',errors='ignore')
            else:
                l=struct.unpack_from('<H',data,p)[0]; p+=2
                if l & 0x8000:
                    l2=struct.unpack_from('<H',data,p)[0]; p+=2
                    l=((l&0x7fff)<<16)|l2
                s=data[p:p+l*2].decode('utf-16le',errors='ignore')
            out.append(s)
        except Exception:
            out.append('')
    return out, csize

def parse_axml(data):
    strings,_ = read_string_pool(data, 8)
    els=[]
    _,_,pool_size = struct.unpack_from('<HHI', data, 8)
    off=8+pool_size
    while off+8<=len(data):
        try: ctype, hsize, csize = struct.unpack_from('<HHI', data, off)
        except struct.error: break
        if csize==0: break
        if ctype==0x0102:
            ns, name_idx = struct.unpack_from('<II', data, off+16)
            attrStart, attrSize, attrCount = struct.unpack_from('<HHH', data, off+24)
            tag = strings[name_idx] if name_idx<len(strings) else '?'
            attrs={}
            apos = off+16+attrStart
            for i in range(attrCount):
                ans, aname, araw = struct.unpack_from('<III', data, apos)
                vsize, vres0, vtype, vdata = struct.unpack_from('<HBBI', data, apos+12)
                aname_s = strings[aname] if aname<len(strings) else '?'
                if araw!=0xFFFFFFFF:
                    val = strings[araw] if araw<len(strings) else str(araw)
                elif vtype==0x03:
                    val = strings[vdata] if vdata<len(strings) else str(vdata)
                elif vtype in (0x10,0x11,0x0f,0x1e):
                    val=str(vdata)
                elif vtype==0x12:
                    val='true' if vdata else 'false'
                elif vtype==0x01:
                    val=f"@0x{vdata:08x}"
                elif vtype==0x00:
                    val=None
                else:
                    val=f"type{vtype}:{vdata}"
                attrs[aname_s]=val
                apos+=attrSize
            els.append((tag,attrs))
        off+=csize
    return strings, els

def dex_parse(data):
    # header: magic8, checksum4, signature20, file_size, header_size, endian, link..., map_off,
    # string_ids_size/off, type_ids_size/off, proto..., field..., method..., class_defs...
    if not data.startswith(b'dex\n'): return {}, []
    fields = struct.unpack_from('<IIII', data, 32)  # string_ids_size, string_ids_off... wait layout below
    # offsets: 52 string_ids_size,56 off, 60 type_ids_size,64 off, 96? Let's use spec offsets:
    string_ids_size, string_ids_off = struct.unpack_from('<II', data, 56)
    type_ids_size, type_ids_off = struct.unpack_from('<II', data, 64)
    class_defs_size, class_defs_off = struct.unpack_from('<II', data, 96)
    def uleb(p):
        r=0; s=0
        while True:
            b=data[p]; p+=1
            r |= (b&0x7f)<<s
            if not (b&0x80): break
            s+=7
        return r,p
    strings=[]
    for i in range(string_ids_size):
        off=struct.unpack_from('<I', data, string_ids_off+i*4)[0]
        try:
            ln,p1=uleb(off)
            s=data[p1:p1+ln*2].decode('utf-16le',errors='ignore') if False else None
            # MUTF-8: decode as utf-8 ignoring embedded: read by bytes until 0, decode utf-8 surrogatepass then fix
            end=data.index(b'\x00', p1)
            raw=data[p1:end]
            s=raw.decode('utf-8',errors='ignore')
            strings.append(s)
        except Exception:
            strings.append('')
    types=[]
    for i in range(type_ids_size):
        idx=struct.unpack_from('<I', data, type_ids_off+i*4)[0]
        types.append(strings[idx] if idx<len(strings) else '?')
    classes=[]
    superclass=[]
    for i in range(class_defs_size):
        base=class_defs_off+i*32
        class_idx, access, super_idx = struct.unpack_from('<III', data, base)
        cname=types[class_idx] if class_idx<len(types) else '?'
        sname=types[super_idx] if 0<=super_idx<len(types) else None
        classes.append(cname); superclass.append(sname)
    return {"string_count":string_ids_size,"type_count":type_ids_size,"class_def_count":class_defs_size}, list(zip(classes,superclass)), strings

def arsc_string_pools(data):
    """Walk ResTable chunks recursively collecting string pools."""
    pools=[]
    def walk(off, end, depth=0):
        if depth>3: return
        while off+8<=end:
            try: ctype, hsize, csize = struct.unpack_from('<HHI', data, off)
            except: break
            if csize==0 or csize<8: break
            if ctype==0x0001:
                try:
                    strs,_=read_string_pool(data, off)
                    pools.append(strs)
                except Exception: pass
            elif ctype in (0x0002, 0x0200):  # ResTable, ResTable_package containers only
                walk(off+hsize, off+csize, depth+1)
            off+=csize
    walk(0, len(data))
    return pools

def cert_info(z):
    infos=[]
    for n in z.namelist():
        if n.startswith('META-INF/') and (n.endswith('.RSA') or n.endswith('.DSA') or n.endswith('.EC')):
            raw=z.read(n)
            with tempfile.NamedTemporaryFile(delete=False,suffix='.rsa') as f:
                f.write(raw); path=f.name
            try:
                out=subprocess.run(['openssl','pkcs7','-inform','DER','-in',path,'-print_certs','-noout','-text'],capture_output=True,text=True,timeout=20)
                txt=out.stdout+out.stderr
                subj=re.search(r'Subject:.*',txt); iss=re.search(r'Issuer:.*',txt)
                ser=re.search(r'Serial Number:.*',txt); nb=re.search(r'Not Before:.*',txt); na=re.search(r'Not After :.*',txt)
                sha=subprocess.run(['openssl','pkcs7','-inform','DER','-in',path,'-print_certs','-outform','PEM'],capture_output=True,timeout=20)
                fp=''
                if sha.returncode==0:
                    p=subprocess.run(['openssl','x509','-noout','-fingerprint','-sha256'],input=sha.stdout,capture_output=True)
                    fp=p.stdout.decode().strip()
                infos.append({"file":n,"subject":subj.group(0) if subj else '',"issuer":iss.group(0) if iss else '',"serial":ser.group(0) if ser else '',"not_before":nb.group(0) if nb else '',"not_after":na.group(0) if na else '',"sha256_fingerprint":fp})
            except Exception as e:
                infos.append({"file":n,"error":str(e)})
            finally:
                os.unlink(path)
    return infos

def analyze(apk_path):
    name=os.path.basename(apk_path)
    z=zipfile.ZipFile(apk_path)
    names=z.namelist()
    sha256=hashlib.sha256()
    with open(apk_path,'rb') as f:
        for chunk in iter(lambda:f.read(1024*1024),b''): sha256.update(chunk)
    result={"file":name,"size_bytes":os.path.getsize(apk_path),"sha256":sha256.hexdigest(),"zip_entries":len(names),
            "top_level":dict(collections.Counter(n.split('/')[0] for n in names).most_common()),
            "extensions":dict(collections.Counter(os.path.splitext(n)[1] or '(none)' for n in names).most_common(25)),
            "signing":cert_info(z)}
    # manifest
    try:
        mstrings, els = parse_axml(z.read('AndroidManifest.xml'))
        manifest={}; sdk={}; app={}; perms=[]; features=[]; activities=[]; services=[]; receivers=[]; providers=[]; meta=[]
        cur=None; cur_filters=[]
        comp_map={}
        for tag,attrs in els:
            if tag=='manifest': manifest=attrs
            elif tag=='uses-sdk': sdk=attrs
            elif tag=='application': app=attrs
            elif tag=='uses-permission': perms.append(attrs)
            elif tag=='uses-feature': features.append(attrs)
            elif tag=='meta-data': meta.append(attrs)
            elif tag in ('activity','activity-alias','service','receiver','provider'):
                entry={"kind":tag,"attrs":attrs,"intent_filters":[]}
                comp_map[id(entry)]=entry
                cur=entry
                {"activity":activities,"activity-alias":activities,"service":services,"receiver":receivers,"provider":providers}[tag].append(entry)
            elif tag=='intent-filter' and cur is not None:
                cur_filters=[{"action":[],"category":[],"data":[]}]
                cur["intent_filters"].append(cur_filters[0])
            elif tag in ('action','category','data') and cur is not None and cur_filters:
                cur_filters[0][tag].append(attrs)
        result["manifest"]=manifest; result["sdk"]=sdk; result["application"]=app
        result["permissions"]=perms; result["features"]=features; result["meta_data"]=meta
        result["activities"]=activities; result["services"]=services; result["receivers"]=receivers; result["providers"]=providers
        result["component_counts"]={"activities":len(activities),"services":len(services),"receivers":len(receivers),"providers":len(providers)}
    except Exception as e:
        result["manifest_error"]=str(e)
    # dex
    all_classes=[]; all_strings=set(); dex_info={}
    soul_classes=[]
    for dexname in sorted([n for n in names if n.endswith('.dex')]):
        data=z.read(dexname)
        info, pairs, strs = dex_parse(data)
        dex_info[dexname]={"size":len(data), **info}
        for c,s in pairs:
            all_classes.append({"class":c,"superclass":s,"dex":dexname})
            if c.startswith('Lcom/mycompany/app/'):
                soul_classes.append({"class":c,"superclass":s})
        all_strings.update(strs)
    result["dex"]=dex_info
    result["total_classes"]=len(all_classes)
    result["soul_class_count"]=len(soul_classes)
    result["soul_classes"]=sorted(set((x["class"],x["superclass"] or '') for x in soul_classes))
    result["soul_classes"]=[{"class":c,"superclass":s or None} for c,s in result["soul_classes"]]
    # top packages
    pkg=collections.Counter()
    for c in all_classes:
        cn=c["class"]
        parts=cn.strip('L;').split('/')
        pkg['/'.join(parts[:3])]+=1
    result["top_packages"]=pkg.most_common(40)
    # interesting strings (bounded)
    def pick(pred, limit=400):
        return sorted([s for s in all_strings if pred(s) and 3<len(s)<400])[:limit]
    result["urls"]=pick(lambda s: s.startswith('http://') or s.startswith('https://'))
    result["create_tables"]=pick(lambda s: s.startswith('CREATE TABLE'), limit=200)
    result["db_names"]=pick(lambda s: s.endswith('.db') or 'DbBook' in s or 'DbAds' in s, limit=100)
    # assets
    result["assets"]=[n for n in names if n.startswith('assets/')]
    # native libs
    result["native_libs"]=[{"path":n,"size":z.getinfo(n).file_size} for n in names if n.startswith('lib/')]
    # layouts (binary xml view tags)
    layouts={}
    for n in sorted([x for x in names if x.startswith('res/layout') and x.endswith('.xml')]):
        try:
            _, lels = parse_axml(z.read(n))
            tags=[t for t,_ in lels]
            layouts[n]=tags
        except Exception as e:
            layouts[n]=[f"parse-error: {e}"]
    result["layouts"]=layouts
    # res inventory
    res_by_dir=collections.Counter()
    for n in names:
        if n.startswith('res/'):
            parts=n.split('/')
            res_by_dir['/'.join(parts[:2])]+=1
    result["res_by_dir"]=dict(res_by_dir.most_common(60))
    result["res_non_library_sample"]=[]
    # arsc strings
    try:
        pools=arsc_string_pools(z.read('resources.arsc'))
        all_arsc=[]
        for p in pools: all_arsc.extend(p)
        result["arsc_pools"]=len(pools); result["arsc_string_count"]=len(all_arsc)
        # keep soul-looking strings
        result["arsc_strings_sample"]=all_arsc[:0]
        # save full to txt separately by caller
        result["_arsc_all"]=all_arsc
    except Exception as e:
        result["arsc_error"]=str(e); result["_arsc_all"]=[]
    return result

def main():
    apks=sorted([os.path.join(ROOT,f) for f in os.listdir(ROOT) if f.endswith('.apk')])
    summary=[]
    for apk in apks:
        print(f"Analyzing {os.path.basename(apk)} ...", flush=True)
        r=analyze(apk)
        arsc_all=r.pop("_arsc_all",[])
        slug=re.sub(r'[^A-Za-z0-9]+','_', r["file"]).strip('_')[:60]
        with open(os.path.join(OUT, slug+".json"),"w",encoding="utf-8") as f:
            json.dump(r,f,indent=1,ensure_ascii=False)
        with open(os.path.join(OUT, slug+".arsc-strings.txt"),"w",encoding="utf-8",errors="ignore") as f:
            f.write("\n".join(arsc_all))
        with open(os.path.join(OUT, slug+".dex-strings-soul.txt"),"w",encoding="utf-8",errors="ignore") as f:
            for c in r["soul_classes"]: f.write(f"{c['class']} extends {c['superclass']}\n")
        summary.append({"file":r["file"],"versionName":r.get("manifest",{}).get("versionName"),"versionCode":r.get("manifest",{}).get("versionCode"),
                        "package":r.get("manifest",{}).get("package"),"minSdk":r.get("sdk",{}).get("minSdkVersion"),"targetSdk":r.get("sdk",{}).get("targetSdkVersion"),
                        "size_mb":round(r["size_bytes"]/1e6,1),"sha256":r["sha256"],"signing":r["signing"],"components":r.get("component_counts"),
                        "permissions":[p.get("name") for p in r.get("permissions",[])],"total_classes":r["total_classes"],"soul_classes":r["soul_class_count"]})
        print(" ->", summary[-1]["versionName"], summary[-1]["total_classes"], "classes,", summary[-1]["soul_classes"], "soul classes")
    with open(os.path.join(OUT,"summary.json"),"w",encoding="utf-8") as f:
        json.dump(summary,f,indent=1,ensure_ascii=False)
    print("DONE", len(summary))

if __name__=="__main__":
    main()

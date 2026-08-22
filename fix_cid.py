"""Fix cid scope issue in server5.py"""
with open('/home/user/cfc/server5.py') as f:
    src = f.read()

# The issue: cid is used in except/finally blocks but defined inside try
# Fix: define cid before the while loop uses it
src = src.replace(
    '        tries = 0\n        while tries <= MAX_RT:',
    '        cid = None\n        tries = 0\n        while tries <= MAX_RT:'
)
src = src.replace(
    '        cid = "cmpl-" + str(int(time.time()*1000)) + "-" + uuid.uuid4().hex[:8]\n        p = None',
    '        p = None'
)

with open('/home/user/cfc/server5.py', 'w') as f:
    f.write(src)
print("Fixed")
try:
    compile(src, 's', 'exec')
    print("SYNTAX OK")
except SyntaxError as e:
    print(f"ERR line {e.lineno}: {e.msg}")
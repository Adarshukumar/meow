"""Debug server5.py cid issue"""
with open('/home/user/cfc/server5.py') as f:
    src = f.read()

# Count cid references
count = src.count('cid')
print(f"cid appears {count} times")

# Check for hidden chars
for i, ch in enumerate(src):
    if ord(ch) > 127:
        print(f"Non-ASCII at {i}: U+{ord(ch):04X} {repr(ch)}")

# Check gen function
import ast
try:
    tree = ast.parse(src)
    for node in ast.walk(tree):
        if isinstance(node, ast.FunctionDef) and node.name == 'gen':
            print(f"Found gen() at line {node.lineno}")
            for n in ast.walk(node):
                if isinstance(n, ast.Name) and n.id == 'cid':
                    print(f"  cid used at line {n.lineno}")
except SyntaxError as e:
    print(f"SYNTAX ERROR: {e}")
except Exception as e:
    print(f"AST ERROR: {e}")

# Try compiling gen() alone
lines = src.split('\n')
gen_start = None; gen_end = None
for i, line in enumerate(lines):
    if 'async def gen():' in line:
        gen_start = i
    if gen_start is not None and i > gen_start:
        if line.strip().startswith('return ') or line.strip().startswith('@'):
            gen_end = i
            break

if gen_start:
    gen_code = '\n'.join(lines[gen_start:gen_end])
    try:
        compile(gen_code, '<gen>', 'exec')
        print("gen() compiles OK")
    except SyntaxError as e:
        print(f"gen() SYNTAX ERROR: {e.lineno}: {e.msg}")
        print(f"  Line: {gen_code.split(chr(10))[e.lineno-1] if e.lineno <= len(gen_code.split(chr(10))) else 'N/A'}")
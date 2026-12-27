"""Archive staged source with Git file modes and line endings."""
from pathlib import Path
import subprocess
import sys
root = Path(sys.argv[1]).resolve()
output = Path(sys.argv[2]).resolve()
subprocess.run(['git', '-C', str(root), 'diff', '--exit-code', '--quiet'], check=True)
tree = subprocess.check_output(['git', '-C', str(root), 'write-tree'], text=True).strip()
subprocess.run(['git', '-C', str(root), 'archive', '--format=tar', '--output='+str(output), tree], check=True)
print(output)

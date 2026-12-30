"""Add flutter_test (sdk) to dev_dependencies of a flutter pubspec if missing."""
import re
import sys

text = open('pubspec.yaml').read()
if 'flutter_test:' not in text:
    text = re.sub(r'(dev_dependencies:\n)', '\\1  flutter_test:\n    sdk: flutter\n', text)
    if 'flutter_test:' not in text:
        # no dev_dependencies section: append one
        text += '\ndev_dependencies:\n  flutter_test:\n    sdk: flutter\n'
    open('pubspec.yaml', 'w').write(text)
print('pubspec ready')

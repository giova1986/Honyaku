"""
Checks the converted model against the mask the original model predicts for the example page of
https://github.com/juvian/Manga-Text-Segmentation (Copyright (c) 2020 julian, MIT licence): they must match.

Usage: check.py model.onnx page.jpg prediction.png
"""
import sys

import numpy as np
import onnxruntime
from PIL import Image

MIN_MATCH = 0.99

session = onnxruntime.InferenceSession(sys.argv[1], providers=['CPUExecutionProvider'])
page = Image.open(sys.argv[2]).convert('RGB')
width, height = page.size
padded = np.zeros(((height + 31) // 32 * 32, (width + 31) // 32 * 32, 3), np.float32)
padded[:height, :width] = np.asarray(page, np.float32) / 255
text = session.run(None, {'image': padded.transpose(2, 0, 1)[None]})[0][0, 0, :height, :width] > 0.5
# The prediction is drawn dark on white
expected = np.asarray(Image.open(sys.argv[3]).convert('L').resize((width, height))) < 128
match = (text & expected).sum() / (text | expected).sum()
print(f'Intersection over union with the original model: {match:.4f}')
sys.exit(0 if match >= MIN_MATCH else 1)

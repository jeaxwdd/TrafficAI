"""Stanford Cars (196 sinif) marka/model modelini ONNX int8'e cevirir.

Kullanim:  python tools/export_cars.py
Cikti:     app/src/main/assets/cars.onnx  +  cars_labels.txt
"""
import json
import os
import sys

import numpy as np
import torch
from transformers import AutoModelForImageClassification
from onnxruntime.quantization import (
    CalibrationDataReader,
    QuantFormat,
    QuantType,
    quantize_static,
)

SRC = "anonauthors/stanford_cars-resnet50"
OUT_DIR = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "assets")
FP32 = os.path.join(OUT_DIR, "cars_fp32.onnx")
INT8 = os.path.join(OUT_DIR, "cars.onnx")
LABELS = os.path.join(OUT_DIR, "cars_labels.txt")
CALIB_DIR = os.path.join(os.path.dirname(__file__), "calib")

MEAN = np.array([0.485, 0.456, 0.406], dtype=np.float32)
STD = np.array([0.229, 0.224, 0.225], dtype=np.float32)


class Reader(CalibrationDataReader):
    def __init__(self, files, input_name, size=224):
        self.files = files
        self.input_name = input_name
        self.size = size
        self.i = 0

    def get_next(self):
        import cv2

        while self.i < len(self.files):
            img = cv2.imread(self.files[self.i])
            self.i += 1
            if img is None:
                continue
            img = cv2.resize(img, (self.size, self.size))[:, :, ::-1].astype(np.float32) / 255.0
            x = ((img - MEAN) / STD).transpose(2, 0, 1)[None]
            return {self.input_name: x.astype(np.float32)}
        return None


class Wrap(torch.nn.Module):
    def __init__(self, m):
        super().__init__()
        self.m = m

    def forward(self, x):
        return self.m(x).logits


def main() -> int:
    os.makedirs(OUT_DIR, exist_ok=True)
    model = AutoModelForImageClassification.from_pretrained(SRC)
    model.eval()

    id2label = model.config.id2label
    labels = [id2label[i] for i in range(len(id2label))]
    with open(LABELS, "w", encoding="utf-8") as f:
        f.write("\n".join(labels))
    print(f"labels: {len(labels)} -> {LABELS}")

    dummy = torch.randn(1, 3, 224, 224)
    torch.onnx.export(
        Wrap(model),
        dummy,
        FP32,
        input_names=["input"],
        output_names=["logits"],
        opset_version=17,
        do_constant_folding=True,
        dynamo=False,
    )
    print(f"fp32: {os.path.getsize(FP32) / 1e6:.1f} MB")

    quantize_static(
        FP32,
        INT8,
        Reader(sorted(
            os.path.join(CALIB_DIR, f) for f in os.listdir(CALIB_DIR)
        ), "input"),
        quant_format=QuantFormat.QDQ,
        per_channel=True,
        weight_type=QuantType.QInt8,
        activation_type=QuantType.QUInt8,
    )
    print(f"int8: {os.path.getsize(INT8) / 1e6:.1f} MB -> {INT8}")

    import onnxruntime as ort

    s = ort.InferenceSession(INT8, providers=["CPUExecutionProvider"])
    out = s.run(None, {"input": np.random.randn(1, 3, 224, 224).astype("float32")})[0]
    print("output shape:", out.shape)
    os.remove(FP32)
    return 0


if __name__ == "__main__":
    sys.exit(main())

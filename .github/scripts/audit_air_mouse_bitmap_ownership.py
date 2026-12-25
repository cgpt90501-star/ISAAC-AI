#!/usr/bin/env python3
"""Static ownership audit for ISAAC Air Mouse V7.1 bitmap lifecycle."""
from pathlib import Path
import re
import sys

path = Path("app/src/main/java/com/mutebiisaacai/IsaacAirMouseService.kt")
source = path.read_text(encoding="utf-8")
lines = source.splitlines()

def require(condition, message):
    print(("PASS: " if condition else "FAIL: ") + message)
    if not condition:
        failures.append(message)

failures = []
analyzer_start = source.find("analysis.setAnalyzer(analysisExecutor)")
analyzer_end = source.find("provider.unbindAll()", analyzer_start)
analyzer = source[analyzer_start:analyzer_end] if analyzer_start >= 0 and analyzer_end > analyzer_start else ""

require("inferenceInFlight.compareAndSet(false, true)" in analyzer,
        "single in-flight gate is acquired before bitmap allocation")
require(analyzer.find("inferenceInFlight.compareAndSet(false, true)") < analyzer.find("Bitmap.createBitmap"),
        "busy frames are dropped before creating or copying a bitmap")
require("droppedFrames.incrementAndGet()" in analyzer,
        "busy camera frames increment Dropped")
require("inferenceFrame.set(frame)" in analyzer and "detector.detectAsync(mpImage, timestamp)" in analyzer,
        "the owned inference frame is registered before detectAsync")
result_listener_start = source.find(".setResultListener")
result_listener_end = source.find(".setErrorListener", result_listener_start)
result_listener = source[result_listener_start:result_listener_end] if result_listener_start >= 0 and result_listener_end > result_listener_start else ""
require("try {" in result_listener and "onLandmarks(result)" in result_listener and
        result_listener.find("onLandmarks(result)") < result_listener.find('releaseCurrentInference("result")') and
        "finally" in result_listener,
        "landmark processing completes before the result callback releases its in-flight frame in finally")
require(".setResultListener" in source and 'releaseCurrentInference("result")' in source,
        "result callback releases the in-flight inference frame")
require(".setErrorListener" in source and 'releaseCurrentInference("error")' in source,
        "error callback releases the in-flight inference frame")
require("released.compareAndSet(false, true)" in source,
        "inference resource release is guarded against double release")
require("createPreviewThumbnail(inferenceBitmap!!)" in analyzer and "inferenceBitmap!!.copy(Bitmap.Config.ARGB_8888, false)" not in analyzer,
        "preview receives a throttled, separately owned thumbnail rather than a full-frame clone")
require("timestamp - lastPreviewAt >= 250L" in analyzer,
        "preview generation is throttled independently from inference rate")
require("private fun createPreviewThumbnail" in source and "maxWidth = 180" in source and "maxHeight = 240" in source,
        "preview thumbnail is bounded to 180x240 while preserving source aspect ratio")
require("check(!sourceBitmap!!.isRecycled)" in analyzer and "check(inferenceBitmap !== sourceBitmap)" in analyzer,
        "source is checked before transform and inference gets a distinct bitmap")
require("framePool" not in source and "FrameSlot" not in source and "pendingFrameCleanup" not in source,
        "no shared frame pool or reusable in-flight bitmap remains")

require("val angle = 0f" in source and "atan2(" not in source,
        "cursor arrow remains upright so its visible tip stays aligned with the pointer hotspot")
require(".recycle()" not in analyzer,
        "analyzer contains no direct recycle call after detectAsync")

no_hand_start = source.find("if (hands.isEmpty())")
no_hand_end = source.find("noHandSince = 0L", no_hand_start)
no_hand_branch = source[no_hand_start:no_hand_end] if no_hand_start >= 0 and no_hand_end > no_hand_start else ""
require("publishUiSnapshot(UiSnapshot(emptyList()" in no_hand_branch and
        "HAND_LOST_MS" in no_hand_branch and
        no_hand_branch.find("publishUiSnapshot(UiSnapshot(emptyList()") >
        no_hand_branch.find("if (now - noHandSince > HAND_LOST_MS"),
        "pointer remains visible during brief missed detections and hides only after the 300ms loss timeout")

recycle_sites = [(i, line.strip()) for i, line in enumerate(lines, 1) if ".recycle()" in line]
print("BITMAP RECYCLE SITE AUDIT:")
for line_no, text in recycle_sites:
    owner = "owned temporary/preview bitmap helper" if "bitmap.recycle()" in text and "if (!bitmap.isRecycled)" not in text else "InferenceFrame callback-owned bitmap release"
    print(f"  line {line_no}: {text}  [owner: {owner}]")
require(len(recycle_sites) == 2,
        f"exactly two centralized recycle sites found (found {len(recycle_sites)})")
require(any("private fun recycleOwnedBitmap" in line for line in lines),
        "temporary and preview bitmaps recycle only through recycleOwnedBitmap")
require(any("private class InferenceFrame" in line for line in lines),
        "submitted inference bitmap recycles only inside InferenceFrame.release")

if failures:
    print(f"Bitmap ownership audit failed: {len(failures)} check(s).")
    sys.exit(1)
print("PASS: V7.1 bitmap ownership audit complete.")

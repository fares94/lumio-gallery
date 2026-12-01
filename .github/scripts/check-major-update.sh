#!/usr/bin/env bash
set -euo pipefail

gradle --build-cache -PtestAbi=x86_64 assembleDebug
adb install -g app/build/outputs/apk/debug/app-debug.apk

classes=(
  ChargingIndexTest CollageExportTest CollageInsetsTest HeaderTest LocalStorageTest MediaBatchRequestsTest MenuSettingsTest
  PeopleRepairTest PhotoEditorToolsTest PhotoTextAndActionsTest VideoViewerZoomTest
  ViewerGestureTest WidgetPrivacyTest TargetedFixesTest ViewportAndHeaderTest PhotoShapeTest
)
filter=$(printf 'com.lumio.gallery.%s,' "${classes[@]}")
gradle --build-cache -PtestAbi=x86_64 \
  "-Pandroid.testInstrumentationRunnerArguments.class=${filter%,}" connectedDebugAndroidTest

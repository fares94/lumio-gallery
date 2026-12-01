#!/usr/bin/env bash
set -euo pipefail

gradle --build-cache -PtestAbi=x86_64 assembleDebug
adb install -g app/build/outputs/apk/debug/app-debug.apk

classes=(
  ChargingIndexTest CollageExportTest HeaderTest MediaBatchRequestsTest MenuSettingsTest
  PeopleRepairTest PhotoEditorToolsTest PhotoTextAndActionsTest VideoViewerZoomTest
  ViewerGestureTest WidgetPrivacyTest
)
filter=$(printf 'com.lumio.gallery.%s,' "${classes[@]}")
gradle --build-cache -PtestAbi=x86_64 \
  "-Pandroid.testInstrumentationRunnerArguments.class=${filter%,}" connectedDebugAndroidTest

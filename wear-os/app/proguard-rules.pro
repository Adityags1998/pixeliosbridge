# Keep BLE/ANCS model classes readable in crash reports
-keep class com.pixelbridge.wear.ble.** { *; }

# Health Services uses protobuf-lite schemas that resolve generated fields by name.
-keep class androidx.health.services.client.proto.** { *; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { <fields>; }

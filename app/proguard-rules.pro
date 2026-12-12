# Release shrinking (R8). No keep rules are needed today (wave 8 slice 1, checked by CI's release-build job):
# - the rule engine bridge passes JSON text to androidx.javascriptengine and reads text back: no reflection, no
#   JavascriptInterface;
# - kotlinx.serialization classes use the compiler plugin's serializers, and the library ships its own R8 rules;
# - Firestore documents are read as maps (no toObject / POJO mapping), so no model class needs keeping;
# - Firebase, Hilt and androidx.javascriptengine ship their own consumer rules.
# Add rules here only with a comment saying why, and run ./gradlew :app:installReleaseCheck on the emulator.

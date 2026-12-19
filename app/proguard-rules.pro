# R8 rules for the release build. Nothing here yet is needed by the game's own code (no reflection, no JNI, no serialization library);
# org.json is the platform's. If a release build ever misbehaves where debug does not, the first suspect is shrinking: add a -keep here.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

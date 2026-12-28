# Started by name in another process, by Shizuku or by root
-keep class files.app.closed.ClosedFiles { <init>(...); }
-keep class files.app.closed.RootFiles { <init>(...); }
# BouncyCastle has parts for desktop Java that Android doesn't know
-dontwarn javax.naming.**

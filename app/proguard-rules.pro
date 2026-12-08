# Mishwari ProGuard / R8 rules.
#
# Intentionally minimal: no extra -keep rules. MapLibre, OkHttp, Room and
# WorkManager all ship their own consumer ProGuard rules, and the app has no
# reflection-heavy custom code that R8 needs to be told about. Add a rule
# here only if a release-build crash or missing class proves one is needed.

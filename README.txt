1) Go to https://fabricmc.net/develop/template/ -> pick Minecraft 1.21.11, MOJANG mappings, Java 21 -> download & unzip.
2) Delete the template's src/main/java/* example files + the example mixin/json files.
3) Copy this zip's src/ over the template's src/ (replace fabric.mod.json too).
4) Run:  ./gradlew build   -> jar in build/libs/ (the one WITHOUT -sources) -> put in mods/ with Fabric API.
5) Launch once, then edit  config/aibot/config.json  and put your Groq key. Restart.
6) In world:  /aibot spawn   then talk:  "bot اقطع 5 خشب"  or hold V and speak.

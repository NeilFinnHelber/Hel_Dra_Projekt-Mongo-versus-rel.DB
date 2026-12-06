# Hel_Dra_Projekt-Mongo-versus-rel.DB

K6 Tests starten mit (K6 muss installiert sein): 

(in cmd)
----------------
k6 run k6\benchmark.js  \
set DATABASE=rel&& set SCALE=10000&& set INDEX=true&& k6 run k6\benchmark.js  \

cd /d "R:\AA--schulaufgaben\dbi niklas\Hel_Dra_Projekt-Mongo-versus-rel.DB\team-project-wise-wolf-facility-main"  \
set MODE=compare&& set SCALES=1000,10000,100000&& k6 run k6\benchmark.js  \

set MODE=crud&& set VUS=10&& set DURATION=30s&& k6 run k6\benchmark.js  \
----------------


Zusatzideen  \
1. MongoDB Sync Driver und ObjectMapper für Datum
2. Zeit beeinflussung bei InsertOne vs InsertMany


zweier gruppen, relationales programmier projekt.  \
4 tabellen (lookup und kreuztabellen) 

no sql api persistierend auf mongo im bestenfall, da soll ein dokument rauskommen, 3 verschiedene skalierungen und laufzeiten miteinander vergleichen

kleine datenbank, mittlere und große datenbank vergleichen 

*ziel ist zu verstehen welche technology aus performance gründen sehr intelligent wäre*

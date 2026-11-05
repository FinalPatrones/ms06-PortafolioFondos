# Calidad de ms06 en local. Lo mismo corre en GitHub Actions en los PR hacia main
# (.github/workflows/calidad.yml).
#   make calidad       javac -Werror + Checkstyle + PMD + pruebas + cobertura >= 80 %
#   make lint          solo compilación y linters
#   make integracion   colección Postman contra ms06, ms01 y ms08 (simulado) ya levantados (ver README)

MS06_URL ?= http://localhost:8106
MS01_URL ?= http://localhost:8101
MS08_URL ?= http://localhost:3108

.PHONY: calidad lint pruebas integracion

calidad:
	./mvnw -B verify

lint:
	./mvnw -B compile checkstyle:check pmd:check

pruebas:
	./mvnw -B test

integracion:
	npx -y newman run postman/ms06-fondos.postman_collection.json -e postman/local.postman_environment.json \
		--env-var baseUrl=$(MS06_URL) --env-var ms01Url=$(MS01_URL) --env-var ms08Url=$(MS08_URL)

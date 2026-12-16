# duel-server

Ranked matchmaking and referee server for [Duel](https://playduel.github.io).
Friend matches stay peer-to-peer; ranked matches run here, so results are
checked by the server instead of self-reported by a player's browser.

Stack: Java 21, Spring Boot 3, plain WebSockets, PostgreSQL, Flyway, Docker.

## Run

```sh
mvn spring-boot:run          # http://localhost:8080/health
mvn verify                   # tests
docker build -t duel-server . && docker run -p 8080:8080 duel-server
```

Work in progress; architecture notes and load-test results will land here.

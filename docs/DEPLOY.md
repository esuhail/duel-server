# Deploying duel-server

## Where to host (researched December 2026)

Requirements: long-lived WebSockets, no sleeping (a sleeping server drops every
live match), Docker, free.

| Option | Free resources | Sleeps? | Verdict |
|---|---|---|---|
| **Oracle Cloud Always Free (Ampere A1, ARM)** | 2 OCPU / 12 GB RAM total since June 2026 (was 4 / 24 GB), 200 GB disk, 10 TB/month egress | No | **Chosen.** Plenty of headroom for the app, Postgres and the load test on one VM. |
| Google Cloud e2-micro (always-free tier) | 1 shared vCPU, 1 GB RAM, US regions only | No | Works, but 1 GB for a JVM + Postgres is tight; you'd pair it with a managed Postgres (e.g. Neon). |
| Koyeb free | 0.1 vCPU, 512 MB | Yes, after 1 h idle; can't be disabled | No: sleeping kills live matches and the wake-up adds seconds. |
| Render free | 0.1 vCPU, 512 MB | Yes, after 15 min idle | No, same reason. |

Trade-offs of the Oracle choice, said plainly:
- **ARM, not x86.** The image is built for both (`linux/amd64,linux/arm64`) by the
  "Publish image" workflow, so this costs nothing in practice.
- **Capacity.** A1 capacity is sometimes "out of host capacity" in popular
  regions; retry, pick a smaller shape (1 OCPU / 6 GB is enough), or another region.
- **Account rules.** Oracle reclaims idle Always Free instances and has changed
  the free limits without much notice (it halved A1 in June 2026). Keep the
  instance busy enough (a running app is) and back up the database (below).
- **You run the box.** OS updates, firewall, backups are on you. That's also
  the resume point: it's a real deployment, not a click-to-deploy demo.
- **Postgres on the same VM** instead of a managed one: no extra account, no
  network hop per query, data survives app restarts in a Docker volume. The cost
  is that backups are your job.

## If A1 is "out of capacity": the 1 GB free VM + Neon

Free-tier ARM capacity is often exhausted (Ashburn especially), and getting it
reliably means upgrading to Pay As You Go. The no-card-risk alternative, and what
this project runs on:

- **VM.Standard.E2.1.Micro** (x86, 1 GB RAM, Always Free on any account) runs the
  app and Caddy via `docker-compose.small.yml`.
- **Neon** free Postgres hosts the database. Its compute suspends after 5 idle
  minutes, so the first query after a quiet spell takes ~1 s. Only sign-ups,
  match endings and REST reads touch the database; live matches don't.
- Memory: the app is capped at 512 MB with a ~300 MB heap. The CI load test
  peaked at 56 MB heap / 237 MB RSS with 200 bots, so this fits.

Steps differ from below only in: shape `VM.Standard.E2.1.Micro`; in Neon, create
a project and copy the **direct** (non-pooler) connection details into `.env`
(see `.env.example`); start with `docker compose -f docker-compose.small.yml up -d`;
and add swap so OS updates don't run out of memory:
```sh
sudo fallocate -l 2G /swapfile && sudo chmod 600 /swapfile && sudo mkswap /swapfile && sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab
```
Backups: Neon keeps point-in-time history on its free tier, so the cron job below isn't needed.

## Steps (Oracle Cloud, Ubuntu 24.04, ARM)

1. **Create the VM.** Compute → Instances → Create. Image: Ubuntu 24.04. Shape:
   `VM.Standard.A1.Flex`, 2 OCPU, 12 GB. Add your SSH public key.
2. **Open ports 80 and 443.** In the VM's subnet security list (Networking →
   Virtual Cloud Networks → your VCN → subnet → Default Security List → Add
   Ingress Rules), add TCP 80 and TCP 443 from `0.0.0.0/0`. A new VCN only allows 22. Ubuntu images on OCI also have iptables
   rules; on the VM:
   ```sh
   sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 80 -j ACCEPT
   sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 443 -j ACCEPT
   sudo netfilter-persistent save
   ```
3. **Get a hostname.** HTTPS needs a domain name. A free one: sign in at
   duckdns.org, create `duel-<you>.duckdns.org`, and point it at the VM's public IP.
4. **Install Docker** on the VM:
   ```sh
   curl -fsSL https://get.docker.com | sudo sh
   sudo usermod -aG docker $USER && newgrp docker
   ```
5. **Configure and start:**
   ```sh
   git clone https://github.com/esuhail/duel-server && cd duel-server
   cp .env.example .env && nano .env   # domain, secrets (see comments)
   docker compose pull && docker compose up -d
   curl https://duel-<you>.duckdns.org/health
   ```
   Caddy fetches the TLS certificate on first start (needs ports 80/443 open).
6. **Point the frontend at it.** In the `duel` repo, set
   `VITE_RANKED_URL=https://duel-<you>.duckdns.org` in `.env.production` and redeploy.

## Updating

Every green push to `main` publishes `ghcr.io/esuhail/duel-server:latest`.
On the VM: `docker compose pull app && docker compose up -d app`.
(The package must be public: GitHub → Packages → duel-server → Package settings → Change visibility.)

## Backups

```sh
# nightly at 03:00, keep 14 days
crontab -e
0 3 * * * cd ~/duel-server && docker compose exec -T db pg_dump -U duel duel | gzip > ~/backups/duel-$(date +\%F).sql.gz && find ~/backups -name 'duel-*.sql.gz' -mtime +14 -delete
```

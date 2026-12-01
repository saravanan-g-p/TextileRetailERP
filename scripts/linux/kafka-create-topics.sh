#!/usr/bin/env bash
# Creates every TRE topic with its production partition count and clean-up policy, before the services start.
# The publishing services also create their topics on startup (Spring NewTopic beans), so this script is for brokers
# that run with auto.create.topics.enable=false and an operator who wants the topics in place first (DEC-T70).
# Existing topics are left as they are.
#
#   KAFKA_HOME=/opt/kafka ./kafka-create-topics.sh [bootstrap-server] [replication-factor]
#
# Defaults: localhost:9092, replication factor 1 (a single broker). Use 3 on a three-broker cluster.
# Keep this list in step with the *Events classes and the topic beans in each service.
set -euo pipefail
: "${KAFKA_HOME:?set KAFKA_HOME to the Kafka installation folder}"
BS="${1:-localhost:9092}"
RF="${2:-1}"
TOPICS="$KAFKA_HOME/bin/kafka-topics.sh"

# name partitions policy (compact = latest snapshot per key, kept for rebuilding reference data; delete = events)
while read -r name parts policy; do
  [ -z "$name" ] && continue
  cfg=()
  if [ "$policy" = compact ]; then
    cfg=(--config cleanup.policy=compact --config min.compaction.lag.ms=3600000)
  fi
  "$TOPICS" --bootstrap-server "$BS" --create --if-not-exists --topic "$name" \
    --partitions "$parts" --replication-factor "$RF" "${cfg[@]}"
done <<'LIST'
tre.organization.location-changed.v1      3 compact
tre.organization.setting-changed.v1       3 compact
tre.organization.period-status-changed.v1 3 compact
tre.catalog.variant-changed.v1            6 compact
tre.catalog.price-changed.v1              6 compact
tre.catalog.tax-rule-changed.v1           6 compact
tre.purchase.po-changed.v1                6 compact
tre.purchase.grn-posted.v1                6 delete
tre.purchase.qc-completed.v1              6 delete
tre.inventory.stock-received.v1           6 delete
tre.inventory.stock-receipt-rejected.v1   6 delete
tre.inventory.stock-issued.v1             6 delete
tre.inventory.sale-issue-failed.v1        6 delete
tre.inventory.stock-adjusted.v1           6 delete
tre.inventory.transfer-dispatched.v1      6 delete
tre.inventory.transfer-received.v1        6 delete
tre.sales.invoice-posted.v1               6 delete
tre.sales.invoice-voided.v1               6 delete
tre.sales.return-posted.v1                6 delete
tre.sales.bill-abandoned.v1               6 delete
LIST
"$TOPICS" --bootstrap-server "$BS" --list | grep '^tre\.'

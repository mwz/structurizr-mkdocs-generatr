# 2. Queue messages with the deposit receipt

Date: 2026-08-02

## Status

Accepted

Supersedes [1. Send collection codes from the API](0001-send-codes-from-the-api.md)

## Context

We need to recover from a failed text submission even when the locker has
already received its receipt. A lost acknowledgement can also cause the
locker to report the same deposit twice.

## Decision

The Collection API will save the receipt, collection code and outgoing
messages in one transaction. A repeated deposit ID returns the saved receipt.
The Notification Worker will claim pending messages and record the outcome
of each delivery attempt.

![From a closed door to a collection code](embed:DepositAndNotify)

## Consequences

The locker can finish the deposit while the SMS Provider is unavailable.
Operators can trace a missing code from the receipt to the queued text.
They also need to monitor how long messages wait for the worker.

# 1. Send collection codes from the API

Date: 2026-07-14

## Status

Superseded by [2. Queue messages with the deposit receipt](0002-queue-messages-with-the-receipt.md)

## Context

When a courier closes a locker door, the recipient needs a collection code.
The first version of Parcel Collection handles a handful of deposits each day.

## Decision

The Collection API will save the deposit, submit the code to the SMS Provider
and return a receipt to the locker.

## Consequences

There is no background process to operate. If the API stops after saving the
deposit but before submitting the text, the parcel is ready for collection
and the recipient has no code. A retry finds the saved receipt and skips the
missing text.

![The API saves deposit D-1042 but stops before sending the code. A retry returns the saved receipt.](figures/missing-collection-code.svg)

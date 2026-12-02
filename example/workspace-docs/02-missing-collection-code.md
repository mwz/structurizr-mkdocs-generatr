# Investigate a missing collection code

The courier saw the door close at North Street. The recipient is still waiting
for a text. Start with the deposit reference on the cabinet display. It follows
the same physical delivery even when the cabinet loses its connection.

![North Street locker display showing deposit D-1042 and the status Waiting for acknowledgement](../img/locker-display.svg)

## 1. Find the deposit receipt

Look up `D-1042` in the Parcel Store. If there is no receipt, compare the
cabinet's connection status with the
[production deployment](../software-systems/parcel-collection-deployment-views.md).
Locker Control keeps the deposit on local storage and retries when the link
returns. Creating a fresh deposit would give the same parcel a second reference.

The display can still say *Waiting for acknowledgement* after the cloud saves
the receipt. If the connection drops on the return trip, the cabinet sends the
same deposit ID again. The API returns the original receipt. The retry keeps the
original collection code and queues no further text.

![When the locker misses the acknowledgement](embed:RepeatDeposit)

## 2. Trace the queued text

If the receipt exists, find its outgoing text in the Parcel Store. A pending
entry means the Notification Worker still has work to do. Read its last attempt
to distinguish a worker backlog from a rejected submission. The
[container view](../software-systems/parcel-collection-container-views.md)
shows which process owns this step.

## 3. Follow the provider reference

After the SMS Provider accepts a text, the worker saves the provider's message
reference. Use it to look up the delivery status. An accepted text can still
be in transit. If delivery failed, use the provider's reason and the recipient
details from the carrier registration to investigate.

The [Parcel Collection dependencies](../software-systems/parcel-collection-dependencies.md)
list the carrier and messaging interfaces. Carrier Tracking can show a parcel
as ready for collection while its text is still in transit.

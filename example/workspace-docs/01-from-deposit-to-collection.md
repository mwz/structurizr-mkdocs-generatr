# From deposit to collection

Carrier Tracking registers a parcel before the courier arrives. Parcel
Collection now knows which parcel to expect and where to send its code. The
courier scans the parcel at North Street, puts it inside and closes the door.

![People and systems in the locker network](embed:LockerNetwork)

In the SVG, select **Parcel Collection** to open its context view. Select the
system again to see its containers, then select **Collection API** to find the
**Deposit Recorder**. The parcel-state diagram on the same page shows when the
parcel becomes ready for collection.

## What happens when the door closes?

The cabinet saves the deposit on local storage and assigns it a reference, such
as `D-1042`. It keeps that record until the Collection API returns a receipt.
The API saves the receipt, the collection code and the messages awaiting
dispatch in one database transaction. If the transaction fails, the cabinet
can submit the same deposit again.

![From a closed door to a collection code](embed:DepositAndNotify)

The Notification Worker picks up the queued text and submits it to the SMS
Provider. It also sends a status update to Carrier Tracking. The courier can
leave as soon as the locker saves the deposit locally.

## When the recipient arrives

The recipient enters the code at North Street. Locker Control asks the
Collection API to validate it for that compartment. Once the door opens, the
cabinet reports collection and the carrier receives the final status update.

If the door closed but the text never arrived, follow the
[missing collection code guide](02-missing-collection-code.md).

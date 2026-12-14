# Parcel locker network

A courier scans a parcel at the North Street locker, puts it in a compartment
and closes the door. The recipient needs a text message with a code to open it.
Between those two events, the locker and the cloud must agree on what happened.

[From deposit to collection](docs/01-from-deposit-to-collection.md) follows one
parcel from carrier registration to pickup. Use the landscape diagram to open
Parcel Collection, then follow the Collection API down to the component that
records the deposit.

[Investigate a missing collection code](docs/02-missing-collection-code.md)
starts at the same locker after the door closes. Follow the deposit reference
from the cabinet to the text provider to find out where delivery stopped.

The [dynamic views](software-systems/parcel-collection-dynamic-views.md) show
the messages in order. Follow the numbered arrows for a successful deposit, then
read the retry sequence from top to bottom to see why it sends no second text.

The [decision log](software-systems/parcel-collection-adrs.md) explains why
Parcel Collection moved text delivery out of the API and into a background
worker.

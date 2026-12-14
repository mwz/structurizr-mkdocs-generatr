workspace "Parcel locker network" "How a parcel reaches its recipient through a neighbourhood locker." {
    !docs workspace-docs

    model {
        courier = person "Courier" "Scans the parcel and closes the compartment door."
        recipient = person "Recipient" "Uses a collection code to open the compartment."

        group "Locker network" {
            locker = softwareSystem "Locker Control" "Operates the cabinet and keeps a local record until the cloud acknowledges each deposit." {
                properties {
                    "Owner" "Locker Operations"
                }
            }
            collection = softwareSystem "Parcel Collection" "Tracks each parcel from carrier registration to collection and issues its collection code." {
                !adrs adrs/parcel-collection
                properties {
                    "Owner" "Collection Services"
                }
                api = container "Collection API" "Accepts registrations and deposits, validates collection codes and records collections." "HTTP service" "Application" {
                    registration = component "Carrier Registration" "Registers the parcel and its recipient before delivery."
                    deposits = component "Deposit Recorder" "Records a deposit once. Returns the saved receipt when the cabinet repeats a deposit ID."
                    redemption = component "Collection Handler" "Validates the single-use code and records collection after the door opens."
                }
                store = container "Parcel Store" "Holds parcel states, deposit receipts and messages waiting for dispatch." "PostgreSQL" "Database"
                worker = container "Notification Worker" "Dispatches queued collection codes and carrier updates. Records the outcome of each attempt." "Background process" "Application"
            }
        }

        group "Delivery partners" {
            carrier = softwareSystem "Carrier Tracking" "Registers expected parcels and shows delivery progress to the carrier." "Partner"
            sms = softwareSystem "SMS Provider" "Accepts text messages for delivery and reports their delivery status." "Partner"
        }

        // System relationships also supply the descriptions and protocols on the Dependencies pages.
        carrier -> collection "Registers expected parcels" "JSON/HTTPS"
        locker -> collection "Reports deposits and collections, and validates codes" "JSON/HTTPS"
        collection -> carrier "Publishes parcel status changes" "Webhook/HTTPS"
        collection -> sms "Submits collection codes and checks delivery status" "JSON/HTTPS"
        courier -> locker "Scans a parcel and closes the door"
        recipient -> locker "Enters the collection code"
        sms -> recipient "Delivers the collection code" "SMS"

        locker -> api "Reports deposits and collections, and validates codes" "JSON/HTTPS"
        api -> store "Reads and updates parcel records" "SQL"
        carrier -> registration "Submits the parcel reference and recipient details" "JSON/HTTPS"
        locker -> deposits "Reports a deposit with a stable deposit ID" "JSON/HTTPS"
        locker -> redemption "Validates the code and reports the door opening" "JSON/HTTPS"
        registration -> store "Creates the expected parcel" "SQL"
        deposits -> store "Saves the receipt, parcel state and outgoing messages together" "SQL"
        redemption -> store "Redeems the code and records collection" "SQL"
        worker -> store "Claims outgoing messages and saves dispatch results" "SQL"
        worker -> sms "Submits the text and checks its delivery status" "JSON/HTTPS"
        worker -> carrier "Sends parcel status updates" "Webhook/HTTPS"

        deploymentEnvironment "Production" {
            deploymentNode "Locker site" {
                deploymentNode "Cabinet controller" "Reads the scanner and door sensor, and saves deposits locally." "Embedded Linux and SQLite" {
                    softwareSystemInstance locker
                }
            }
            deploymentNode "Collection cloud" {
                deploymentNode "Application service" {
                    containerInstance api
                    containerInstance worker
                }
                deploymentNode "Managed database" {
                    containerInstance store
                }
            }
        }
    }

    views {
        properties {
            "c4plantuml.tags" "true"
        }
        systemLandscape "LockerNetwork" {
            include *
            title "People and systems in the locker network"
            autoLayout tb
        }
        systemContext locker "LockerContext" {
            include *
            title "Who uses a locker cabinet?"
            autoLayout lr
        }
        image locker "LockerDisplay" {
            image pictures/locker-display.svg
            title "What the courier sees after a deposit"
            description "The cabinet displays its local deposit reference while it waits for a receipt from Parcel Collection."
        }
        systemContext collection "CollectionContext" {
            include *
            title "Who exchanges data with Parcel Collection?"
            !script groovy {
                view.setDescription("Operated by " + view.getSoftwareSystem().getProperties().get("Owner"))
            }
            autoLayout lr
        }
        container collection "CollectionContainers" {
            include api store worker locker carrier sms
            title "Inside Parcel Collection"
            properties {
                "generatr.plantuml.layout" "elk"
            }
            autoLayout tb
        }
        component api "CollectionComponents" {
            include registration deposits redemption locker carrier store
            title "How the Collection API changes parcel state"
            autoLayout tb
        }
        image api "ParcelStates" {
            image parcel-states.svg
            title "Parcel states"
            description "The first deposit makes a parcel ready for collection. A repeated deposit leaves it in the same state."
        }

        dynamic collection "DepositAndNotify" {
            title "From a closed door to a collection code"
            locker -> api "Report the deposit"
            api -> store "Save receipt, code and outgoing messages"
            api -> locker "Acknowledge the deposit"
            worker -> store "Claim the collection text"
            worker -> sms "Submit the code for delivery"
            worker -> store "Save the provider reference"
        }
        dynamic collection "RepeatDeposit" {
            title "When the locker misses the acknowledgement"
            properties {
                "plantuml.sequenceDiagram" "true"
            }
            locker -> api "Report deposit D-1042"
            api -> store "Commit receipt and outgoing messages"
            api -> locker "Send receipt (connection drops)"
            locker -> api "Retry deposit D-1042"
            api -> store "Read the existing receipt"
            api -> locker "Return the original receipt"
        }
        deployment collection "Production" "ProductionDeployment" {
            include *
            title "From the locker site to the collection cloud"
            autoLayout lr
        }

        styles {
            element "Group" {
                color #705669
            }
            element "Person" {
                shape Person
                background #ffd166
                color #322338
            }
            element "Software System" {
                background #5c2857
                color #ffffff
            }
            element "Partner" {
                background #315aaa
                color #ffffff
            }
            element "Application" {
                background #b13f23
                color #ffffff
            }
            element "Component" {
                background #ffdfc2
                color #322338
            }
            element "Database" {
                shape Cylinder
                background #a6dfbf
                color #183e31
            }
            relationship "Relationship" {
                style solid
            }
        }
    }
}

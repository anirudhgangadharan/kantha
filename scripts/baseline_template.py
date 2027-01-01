#!/usr/bin/env python3
"""Create prompt references for the 100-clip PocketFlow phone baseline."""

import argparse
import csv
from pathlib import Path

PLACES = (
    "Bengaluru Pune Hyderabad Chennai Mumbai Kolkata Ahmedabad Kochi Thiruvananthapuram "
    "Coimbatore Mysuru Mangaluru Bhubaneswar Guwahati Shillong Jaipur Udaipur Lucknow "
    "Varanasi Patna Ranchi Indore Nagpur Nashik Panaji"
).split()
TERMS = (
    "Kotlin Rust TinyASR PocketFlow GitHub PostgreSQL Kubernetes Docker Linux Android "
    "OnePlus Snapdragon OxygenOS PyTorch Zipformer Silero Gradle Jetpack JSON SQLite "
    "Python NumPy Bluetooth Vulkan Unicode"
).split()
EVERYDAY = [
    "I will call you when I reach home.",
    "Can we move the meeting to Friday morning?",
    "Please leave the package beside the front door.",
    "I need to pick up some vegetables on the way back.",
    "The train usually arrives before eight.",
    "Please do not close the window yet.",
    "I think we have enough time to finish.",
    "Could you send me the address again?",
    "I left my keys next to the water bottle.",
    "Let us take a short break before lunch.",
    "The office will be closed next Monday.",
    "She said the shop opens at nine.",
    "I am running a little late this evening.",
    "Where did you put the blue folder?",
    "We should leave before the traffic gets worse.",
    "Please remind me to pay the electricity bill.",
    "I already bought a ticket for the return journey.",
    "It might rain after sunset today.",
    "I have to finish two more tasks before dinner.",
    "Can you hear me clearly from there?",
    "We found a quiet table near the entrance.",
    "The delivery arrived earlier than expected.",
    "I will check the details and get back to you.",
    "Please bring a pen and a small notebook.",
    "That was the best cup of tea I had all week.",
]
NOISY = [
    "I can meet you near the main gate.",
    "Take the second turning after the bridge.",
    "The bus stop is across from the bank.",
    "Please wait while I check the platform number.",
    "I bought three mangoes and some fresh bread.",
    "The next bus should arrive in five minutes.",
    "Call me again once the music stops.",
    "Keep your bag close while you cross the road.",
    "We can talk after the train leaves.",
    "Please speak a little more slowly.",
    "I can see the store from the pavement.",
    "The water is boiling in the kitchen.",
    "Put the bag down next to this chair.",
    "I will join you after the last call.",
    "There is a bit of wind outside today.",
    "I need to turn left at the traffic light.",
    "The cafe is busy but there is room upstairs.",
    "I have your book in my backpack.",
    "Could you repeat the last sentence?",
    "The fan is running at full speed.",
    "We can wait here until it gets quieter.",
    "I will read the message later tonight.",
    "The doorbell rang twice just now.",
    "Please check whether the shop is still open.",
    "I can see the bus coming down the street.",
]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    groups = {
        "everyday": [(value, "") for value in EVERYDAY],
        "indian-names": [(f"I am planning to visit {name} next month.", name) for name in PLACES],
        "technical": [(f"I used {term} for a small project this week.", term) for term in TERMS],
        "noisy": [(value, "") for value in NOISY],
    }
    assert all(len(rows) == 25 for rows in groups.values())
    with args.output.open("x", encoding="utf-8", newline="") as stream:
        writer = csv.writer(stream, delimiter="\t", lineterminator="\n")
        writer.writerow(("id", "group", "reference", "term"))
        for n, (group, rows) in enumerate(groups.items()):
            for i, (text, term) in enumerate(rows, 1):
                writer.writerow((f"clip-{n * 25 + i:03d}", group, text, term))


if __name__ == "__main__":
    main()

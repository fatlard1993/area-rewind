# What changes with an area

Villagers remember their bed, workstation and bell by position, and each of those counts how many villagers hold it. After a job:

- a villager that went with the area gives back the bed or workstation it held outside it;
- the area's beds and workstations start out free, and are claimed again by the villagers now in the area, then by villagers within 8 chunks of it who held them before;
- a restored villager keeps a bed or workstation outside the area if it is still there and free;
- any villager whose place is gone or taken forgets it, and goes looking for another.

A villager more than 8 chunks away that still remembers a place in the area is not reached. It finds the place changed when it walks back.

A reset area generates again from the world's seed, so the edges of the area can show seams against the land around it, as any newly generated chunk next to old ones does. A structure that crossed the edge is cut there.

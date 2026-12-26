-- Her start houses (2026-11-28): hand-picked, a few per town and one for each other cluster of houses,
-- away from spawn houses and from where players like to build bases (fire and police stations, gas stations,
-- warehouses, churches, schools, farms, mansions, the water). Each checked in game: an outside door, a yard
-- that reaches the road, no water close, no map story. x, y, z: a spot in her room. herd: how many zombies.
-- Made by the survey tools (scripts/sites: sites.py, survey.py, sites_pick.py; survey.py runs from llmnpc_test); edit by hand if need be.
LLMNPC_Sites = {
    { area = "Brandenburg", x = 1942, y = 6040, z = 0, herd = 10 },   -- house at 1939,6037
    { area = "Brandenburg", x = 2177, y = 5867, z = 0, herd = 10 },   -- house at 2173,5862
    { area = "Brandenburg", x = 2244, y = 5866, z = 0, herd = 10 },   -- house at 2237,5863
    { area = "Echo Creek", x = 3478, y = 10879, z = 0, herd = 8 },   -- house at 3476,10873
    { area = "Echo Creek", x = 3490, y = 10980, z = 0, herd = 10 },   -- house at 3483,10976
    { area = "Echo Creek", x = 3478, y = 10901, z = 0, herd = 8 },   -- house at 3476,10900
    { area = "Ekron", x = 463, y = 9692, z = 0, herd = 10 },   -- house at 455,9689
    { area = "Ekron", x = 520, y = 9795, z = 0, herd = 10 },   -- house at 516,9788
    { area = "Ekron", x = 460, y = 9713, z = 0, herd = 10 },   -- house at 453,9711
    { area = "Fallas Lake", x = 7190, y = 8390, z = 0, herd = 10 },   -- house at 7184,8385
    { area = "Fallas Lake", x = 7164, y = 8335, z = 0, herd = 10 },   -- house at 7161,8334
    { area = "Fallas Lake", x = 7191, y = 8362, z = 0, herd = 10 },   -- house at 7183,8359
    { area = "Irvington", x = 1933, y = 14273, z = 0, herd = 10 },   -- house at 1926,14269
    { area = "Irvington", x = 2057, y = 14319, z = 0, herd = 10 },   -- house at 2051,14315
    { area = "Louisville", x = 13445, y = 1967, z = 0, herd = 10 },   -- house at 13440,1964
    { area = "Louisville", x = 13585, y = 2437, z = 0, herd = 10 },   -- house at 13582,2433
    { area = "Louisville", x = 12825, y = 3548, z = 0, herd = 10 },   -- house at 12821,3543
    { area = "Louisville", x = 13911, y = 2906, z = 0, herd = 10 },   -- house at 13906,2900
    { area = "Louisville", x = 12236, y = 1964, z = 0, herd = 10 },   -- house at 12229,1960
    { area = "Louisville", x = 12855, y = 3157, z = 0, herd = 10 },   -- house at 12848,3152
    { area = "Louisville", x = 12255, y = 2432, z = 0, herd = 10 },   -- house at 12251,2429
    { area = "Louisville", x = 12277, y = 3050, z = 0, herd = 10 },   -- house at 12268,3039
    { area = "March Ridge", x = 10278, y = 12638, z = 0, herd = 10 },   -- house at 10274,12632
    { area = "March Ridge", x = 10249, y = 12637, z = 0, herd = 10 },   -- house at 10245,12632
    { area = "March Ridge", x = 10248, y = 12667, z = 0, herd = 10 },   -- house at 10244,12660
    { area = "Muldraugh", x = 10857, y = 9892, z = 0, herd = 10 },   -- house at 10851,9889
    { area = "Muldraugh", x = 10881, y = 9903, z = 0, herd = 10 },   -- house at 10878,9900
    { area = "Muldraugh", x = 10784, y = 9960, z = 0, herd = 10 },   -- house at 10779,9955
    { area = "Riverside", x = 6423, y = 5379, z = 0, herd = 10 },   -- house at 6415,5376
    { area = "Riverside", x = 6436, y = 5349, z = 0, herd = 10 },   -- house at 6434,5347
    { area = "Riverside", x = 6441, y = 5521, z = 0, herd = 10 },   -- house at 6434,5515
    { area = "Rosewood", x = 8245, y = 11718, z = 0, herd = 10 },   -- house at 8237,11715
    { area = "Rosewood", x = 8285, y = 11616, z = 0, herd = 10 },   -- house at 8278,11616
    { area = "Rosewood", x = 8183, y = 11596, z = 0, herd = 10 },   -- house at 8177,11593
    { area = "Valley Station", x = 13055, y = 5212, z = 0, herd = 8 },   -- house at 13052,5210
    { area = "Valley Station", x = 13056, y = 5240, z = 0, herd = 10 },   -- house at 13051,5235
    { area = "Valley Station", x = 12631, y = 5733, z = 0, herd = 10 },   -- house at 12626,5727
    { area = "West Point", x = 11627, y = 6817, z = 0, herd = 10 },   -- house at 11621,6811
    { area = "West Point", x = 11656, y = 6850, z = 0, herd = 10 },   -- house at 11653,6846
    { area = "West Point", x = 11670, y = 6878, z = 0, herd = 10 },   -- house at 11665,6874
    { area = "east of Irvington", x = 2931, y = 14616, z = 0, herd = 8 },   -- house at 2925,14612
    { area = "east of Irvington", x = 2654, y = 14540, z = 0, herd = 8 },   -- house at 2653,14534
    { area = "east of Valley Station", x = 14024, y = 5523, z = 0, herd = 10 },   -- house at 14020,5518
    { area = "south of Fallas Lake", x = 7663, y = 9418, z = 0, herd = 10 },   -- house at 7659,9413
    { area = "south of Muldraugh", x = 10686, y = 10479, z = 0, herd = 10 },   -- house at 10678,10476
    { area = "west of West Point", x = 10937, y = 6667, z = 0, herd = 10 },   -- house at 10932,6660
}

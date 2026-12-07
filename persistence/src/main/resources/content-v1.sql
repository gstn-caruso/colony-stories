INSERT INTO catalog_terrain VALUES ('SOIL', 1), ('GRASS', 1), ('SAND', 2), ('STONE', 2), ('WATER', -1);
INSERT INTO catalog_items VALUES ('WOOD', 'madera', 16, 4), ('FOOD', 'comida', 16, 4), ('STONE', 'piedra', 16, 4);
INSERT INTO catalog_buildings VALUES
    ('CEMETERY', 'Cementerio', 4, 3, 'STONE', 12, 48),
    ('REPAIR_WORKSHOP', 'Taller de reparación', 4, 3, 'WOOD', 10, 40),
    ('SCHOOL', 'Escuela', 5, 4, 'WOOD', 16, 64),
    ('FAMILY_HOME', 'Vivienda familiar', 5, 4, 'WOOD', 14, 56),
    ('CABIN', 'Cabaña', 4, 3, 'WOOD', 8, 32),
    ('DEPOT', 'Depósito', 5, 4, 'WOOD', 12, 48),
    ('COOP', 'Gallinero', 4, 3, 'WOOD', 6, 24),
    ('WALL', 'Pared', 1, 1, 'WOOD', 1, 4),
    ('DOOR', 'Puerta', 1, 1, 'WOOD', 2, 8),
    ('BED', 'Cama', 1, 2, 'WOOD', 3, 12),
    ('WOOD_FLOOR', 'Piso de madera', 1, 1, 'WOOD', 1, 4),
    ('STONE_FLOOR', 'Piso de piedra', 1, 1, 'STONE', 1, 6),
    ('DIRT_FLOOR', 'Piso de tierra', 1, 1, 'WOOD', 0, 2),
    ('TRADE_POST', 'Puesto comercial', 1, 1, 'WOOD', 4, 16);
INSERT INTO catalog_resources VALUES ('TREE', 12, 6), ('ROCK', 12, 6), ('BUSH', 0, 4);
INSERT INTO catalog_crops VALUES
    ('VEGETABLE', 'Huerta de lechuga', 18, 32, 6),
    ('ORCHARD', 'Manzano injertado', 270, 32, 8),
    ('COOP', 'Gallinero', 4, 32, 6);
INSERT INTO catalog_professions VALUES
    ('FREE', 'Sin oficio fijo'), ('GATHER', 'Recolección'), ('HAUL', 'Transporte'),
    ('LUMBER', 'Tala'), ('FARM', 'Agricultura'), ('BUILD', 'Construcción'), ('TEACH', 'Docencia'),
    ('REPAIR', 'Reparador');
INSERT INTO catalog_species VALUES ('HEN', 2, 26);
INSERT INTO catalog_scenarios VALUES ('TECHNICAL', 16, 16, 0, 0, 0), ('CLEARING', 64, 64, 2, 2, 0),
    ('EXPANDED', 128, 128, 12, 12, 4);

package com.casms.coreiam;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import static com.casms.coreiam.CatalogInput.*;
import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.FleetDtos.*;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

final class ShipManifestValidator {
    private static final BigDecimal GEOMETRY_BOUND = new BigDecimal("1000000000");

    static Manifest validate(Manifest input) {
        required(input);
        if (!Integer.valueOf(1).equals(input.schemaVersion()) || !"MODEL_LOCAL".equals(input.coordinateSystem())) {
            throw error(BAD_REQUEST);
        }
        BigDecimal length = dimension(input.lengthMeters(), 3, "999999999.999");
        BigDecimal beam = dimension(input.beamMeters(), 3, "999999999.999");
        if (beam.compareTo(length) > 0) {
            throw error(BAD_REQUEST);
        }
        BigDecimal tonnage = input.grossTonnage() == null ? null : dimension(input.grossTonnage(), 3, "999999999.999");
        BigDecimal units = dimension(input.modelUnitsPerMeter(), 6, "9999999999.999999");
        int capacity = positive(input.capacity());
        String asset = optional(input.assetReference(), 200);
        String digest = optional(input.assetSha256(), 64);
        if ((asset == null) != (digest == null)) {
            throw error(BAD_REQUEST);
        }
        if (asset != null) {
            if (!asset.matches("[A-Za-z0-9][A-Za-z0-9._/-]*") || asset.contains("..")
                    || asset.endsWith("/") || asset.contains("//") || !digest.matches("[a-fA-F0-9]{64}")) {
                throw error(BAD_REQUEST);
            }
            digest = digest.toLowerCase(Locale.ROOT);
        }

        var decks = decks(input.decks());
        Set<String> deckCodes = new HashSet<>();
        decks.forEach(deck -> deckCodes.add(deck.code()));
        var areas = areas(input.areas(), deckCodes, capacity);
        var cabins = cabins(input.cabins(), deckCodes);
        var physicalIds = new HashSet<String>(deckCodes);
        for (ModelArea area : areas) {
            if (!physicalIds.add(area.code())) {
                throw error(BAD_REQUEST);
            }
        }
        for (ModelCabin cabin : cabins) {
            if (!physicalIds.add(cabin.code())) {
                throw error(BAD_REQUEST);
            }
        }
        return new Manifest(1, optional(input.manufacturer(), 200), length, beam, tonnage, capacity,
                "MODEL_LOCAL", text(input.coordinateUnit(), 30), units, asset, digest, decks, areas, cabins);
    }

    private static List<ModelDeck> decks(List<ModelDeck> inputs) {
        if (inputs == null || inputs.isEmpty() || inputs.size() > 50) {
            throw error(BAD_REQUEST);
        }
        var codes = new HashSet<String>();
        var ordinals = new HashSet<Integer>();
        var normalized = new ArrayList<ModelDeck>();
        for (ModelDeck input : inputs) {
            required(input);
            String deck = code(input.code());
            int ordinal = required(input.ordinal());
            if (ordinal < 0 || !codes.add(deck) || !ordinals.add(ordinal)) {
                throw error(BAD_REQUEST);
            }
            normalized.add(new ModelDeck(deck, text(input.name(), 200), ordinal));
        }
        return List.copyOf(normalized);
    }

    private static List<ModelArea> areas(List<ModelArea> inputs, Set<String> deckCodes, int capacity) {
        if (inputs == null || inputs.isEmpty() || inputs.size() > 500) {
            throw error(BAD_REQUEST);
        }
        Map<String, ModelArea> byCode = new java.util.LinkedHashMap<>();
        for (ModelArea input : inputs) {
            required(input);
            String area = code(input.code());
            String deck = code(input.deckCode());
            Integer areaCapacity = optionalPositive(input.capacity());
            if (!deckCodes.contains(deck) || areaCapacity != null && areaCapacity > capacity) {
                throw error(BAD_REQUEST);
            }
            String parent = input.parentAreaCode() == null ? null : code(input.parentAreaCode());
            if (byCode.putIfAbsent(area, new ModelArea(area, deck, text(input.name(), 200),
                    required(input.areaType()), areaCapacity, parent, geometry(input.geometry()))) != null) {
                throw error(BAD_REQUEST);
            }
        }
        var resolved = new HashSet<String>();
        for (ModelArea area : byCode.values()) {
            var path = new HashSet<String>();
            ModelArea cursor = area;
            while (cursor != null && !resolved.contains(cursor.code())) {
                if (!path.add(cursor.code()) || !area.deckCode().equals(cursor.deckCode())) {
                    throw error(BAD_REQUEST);
                }
                String parent = cursor.parentAreaCode();
                cursor = parent == null ? null : byCode.get(parent);
                if (parent != null && (cursor == null || !area.deckCode().equals(cursor.deckCode()))) {
                    throw error(BAD_REQUEST);
                }
            }
            resolved.addAll(path);
        }
        return List.copyOf(byCode.values());
    }

    private static List<ModelCabin> cabins(List<ModelCabin> inputs, Set<String> deckCodes) {
        if (inputs == null) {
            return List.of();
        }
        if (inputs.size() > 1000) {
            throw error(BAD_REQUEST);
        }
        var result = new ArrayList<ModelCabin>();
        for (ModelCabin input : inputs) {
            required(input);
            String deck = code(input.deckCode());
            if (!deckCodes.contains(deck)) {
                throw error(BAD_REQUEST);
            }
            result.add(new ModelCabin(code(input.code()), deck, text(input.name(), 200), geometry(input.geometry())));
        }
        return List.copyOf(result);
    }

    private static Geometry geometry(Geometry input) {
        required(input);
        var matrix = vector(input.worldMatrix(), 16);
        if (matrix.get(3).signum() != 0 || matrix.get(7).signum() != 0 || matrix.get(11).signum() != 0
                || matrix.get(15).compareTo(BigDecimal.ONE) != 0 || determinant(matrix).signum() == 0) {
            throw error(BAD_REQUEST);
        }
        if (input.boundsMin() == null && input.boundsMax() == null) {
            return new Geometry(matrix, null, null);
        }
        var min = vector(input.boundsMin(), 3);
        var max = vector(input.boundsMax(), 3);
        for (int axis = 0; axis < 3; axis++) {
            if (min.get(axis).compareTo(max.get(axis)) > 0) {
                throw error(BAD_REQUEST);
            }
        }
        return new Geometry(matrix, min, max);
    }

    private static List<BigDecimal> vector(List<BigDecimal> vector, int size) {
        if (vector == null || vector.size() != size) {
            throw error(BAD_REQUEST);
        }
        var result = new ArrayList<BigDecimal>();
        for (BigDecimal value : vector) {
            if (value == null || value.abs().compareTo(GEOMETRY_BOUND) > 0 || value.stripTrailingZeros().scale() > 16) {
                throw error(BAD_REQUEST);
            }
            result.add(value.stripTrailingZeros());
        }
        return List.copyOf(result);
    }

    private static BigDecimal determinant(List<BigDecimal> m) {
        return m.get(0).multiply(m.get(5).multiply(m.get(10)).subtract(m.get(6).multiply(m.get(9))))
                .subtract(m.get(4).multiply(m.get(1).multiply(m.get(10)).subtract(m.get(2).multiply(m.get(9)))))
                .add(m.get(8).multiply(m.get(1).multiply(m.get(6)).subtract(m.get(2).multiply(m.get(5)))));
    }

    private static BigDecimal dimension(BigDecimal value, int scale, String limit) {
        if (value == null || value.signum() <= 0 || value.stripTrailingZeros().scale() > scale
                || value.compareTo(new BigDecimal(limit)) > 0) {
            throw error(BAD_REQUEST);
        }
        return value.stripTrailingZeros();
    }

    private ShipManifestValidator() {}
}


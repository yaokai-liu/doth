package loi.doth.world.model.io;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import loi.doth.world.model.data.WorldSpaceSnapshot;
import loi.doth.world.model.data.WorldSpaceSnapshot.BorderSegment;
import loi.doth.world.model.data.WorldSpaceSnapshot.Settlement;
import loi.doth.world.model.data.WorldSpaceSnapshot.SiteAnchor;
import loi.doth.world.model.data.WorldSpaceSnapshot.TerritoryField;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Objects;

public final class WorldSpaceSnapshotIO {
    public static final int SCHEMA_VERSION = 2;
    public static final String DEFAULT_FILE_NAME = "doth_world_space.json";

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private WorldSpaceSnapshotIO() {
    }

    public static final Codec<TerritoryField> TERRITORY_FIELD_CODEC = RecordCodecBuilder.create(instance ->
            instance.group(
                    Codec.INT.fieldOf("resolution").forGetter(TerritoryField::resolution),
                    Codec.STRING.listOf().fieldOf("polityIds").forGetter(TerritoryField::polityIds),
                    Codec.STRING.listOf().fieldOf("cultureIds").forGetter(TerritoryField::cultureIds),
                    Codec.FLOAT.listOf().fieldOf("influences").forGetter(TerritoryField::influences)
            ).apply(instance, TerritoryField::new)
    );

    public static final Codec<Settlement> SETTLEMENT_CODEC = RecordCodecBuilder.create(instance ->
            instance.group(
                    Codec.STRING.fieldOf("settlementId").forGetter(Settlement::settlementId),
                    Codec.STRING.fieldOf("regionId").forGetter(Settlement::regionId),
                    Codec.DOUBLE.fieldOf("x").forGetter(Settlement::x),
                    Codec.DOUBLE.fieldOf("y").forGetter(Settlement::y),
                    Codec.STRING.fieldOf("cultureId").forGetter(Settlement::cultureId),
                    Codec.STRING.fieldOf("ownerPolityId").forGetter(Settlement::ownerPolityId),
                    Codec.BOOL.fieldOf("active").forGetter(Settlement::active)
            ).apply(instance, Settlement::new)
    );

    public static final Codec<SiteAnchor> SITE_ANCHOR_CODEC = RecordCodecBuilder.create(instance ->
            instance.group(
                    Codec.STRING.fieldOf("dungeonSiteId").forGetter(SiteAnchor::dungeonSiteId),
                    Codec.STRING.fieldOf("kind").forGetter(SiteAnchor::kind),
                    Codec.DOUBLE.fieldOf("x").forGetter(SiteAnchor::x),
                    Codec.DOUBLE.fieldOf("y").forGetter(SiteAnchor::y),
                    Codec.STRING.fieldOf("sourceEventId").forGetter(SiteAnchor::sourceEventId)
            ).apply(instance, SiteAnchor::new)
    );

    public static final Codec<BorderSegment> BORDER_SEGMENT_CODEC = RecordCodecBuilder.create(instance ->
            instance.group(
                    Codec.STRING.fieldOf("borderType").forGetter(BorderSegment::borderType),
                    Codec.DOUBLE.fieldOf("x1").forGetter(BorderSegment::x1),
                    Codec.DOUBLE.fieldOf("y1").forGetter(BorderSegment::y1),
                    Codec.DOUBLE.fieldOf("x2").forGetter(BorderSegment::x2),
                    Codec.DOUBLE.fieldOf("y2").forGetter(BorderSegment::y2),
                    Codec.STRING.fieldOf("sideA").forGetter(BorderSegment::sideA),
                    Codec.STRING.fieldOf("sideB").forGetter(BorderSegment::sideB)
            ).apply(instance, BorderSegment::new)
    );

    public static final Codec<WorldSpaceSnapshot> CODEC = RecordCodecBuilder.create(instance ->
            instance.group(
                    Codec.DOUBLE.fieldOf("worldExtent").forGetter(WorldSpaceSnapshot::worldExtent),
                    TERRITORY_FIELD_CODEC.fieldOf("territoryField").forGetter(WorldSpaceSnapshot::territoryField),
                    SETTLEMENT_CODEC.listOf().fieldOf("settlements").forGetter(WorldSpaceSnapshot::settlements),
                    SITE_ANCHOR_CODEC.listOf().fieldOf("dungeonAnchors").forGetter(WorldSpaceSnapshot::dungeonAnchors),
                    BORDER_SEGMENT_CODEC.listOf().fieldOf("borders").forGetter(WorldSpaceSnapshot::borders)
            ).apply(instance, WorldSpaceSnapshot::new)
    );

    private static final class VersionedEnvelope {
        int schemaVersion = SCHEMA_VERSION;
        Double worldExtent;
        TerritoryField territoryField;
        List<Settlement> settlements;
        List<SiteAnchor> dungeonAnchors;
        List<BorderSegment> borders;
    }

    public static String toJson(WorldSpaceSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot must not be null");
        VersionedEnvelope envelope = new VersionedEnvelope();
        envelope.schemaVersion = SCHEMA_VERSION;
        envelope.worldExtent = snapshot.worldExtent();
        envelope.territoryField = snapshot.territoryField();
        envelope.settlements = snapshot.settlements();
        envelope.dungeonAnchors = snapshot.dungeonAnchors();
        envelope.borders = snapshot.borders();
        return GSON.toJson(envelope);
    }

    public static WorldSpaceSnapshot fromJson(String json) {
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("WorldSpaceSnapshot JSON must not be blank");
        }
        VersionedEnvelope envelope;
        try {
            envelope = GSON.fromJson(json, VersionedEnvelope.class);
        } catch (JsonParseException e) {
            throw new IllegalStateException("Corrupted WorldSpaceSnapshot JSON: " + e.getMessage(), e);
        }
        return unwrapAndValidate(envelope);
    }

    public static void writeFile(Path targetFile, WorldSpaceSnapshot snapshot) throws IOException {
        Objects.requireNonNull(targetFile, "targetFile must not be null");
        Path normalized = targetFile.toAbsolutePath().normalize();
        Path parent = normalized.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        Path tempFile = normalized.resolveSibling(normalized.getFileName() + ".tmp");
        try (Writer writer = Files.newBufferedWriter(tempFile, StandardCharsets.UTF_8)) {
            writer.write(toJson(snapshot));
        }

        try {
            Files.move(tempFile, normalized, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tempFile, normalized, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static WorldSpaceSnapshot readFile(Path sourceFile) throws IOException {
        Objects.requireNonNull(sourceFile, "sourceFile must not be null");
        Path normalized = sourceFile.toAbsolutePath().normalize();
        try (Reader reader = Files.newBufferedReader(normalized, StandardCharsets.UTF_8)) {
            VersionedEnvelope envelope = GSON.fromJson(reader, VersionedEnvelope.class);
            return unwrapAndValidate(envelope);
        } catch (JsonParseException e) {
            throw new IOException("Corrupted WorldSpaceSnapshot file: " + normalized, e);
        }
    }

    private static WorldSpaceSnapshot unwrapAndValidate(VersionedEnvelope envelope) {
        if (envelope == null) {
            throw new IllegalStateException("WorldSpaceSnapshot payload is empty or null");
        }
        if (envelope.schemaVersion != SCHEMA_VERSION) {
            throw new IllegalStateException(
                    "Unsupported WorldSpaceSnapshot schemaVersion: " + envelope.schemaVersion
                            + " (expected " + SCHEMA_VERSION + ")"
            );
        }
        if (envelope.worldExtent == null || !Double.isFinite(envelope.worldExtent) || envelope.worldExtent <= 0.0) {
            throw new IllegalStateException("WorldSpaceSnapshot worldExtent must be finite and > 0");
        }
        if (envelope.territoryField == null
                || envelope.territoryField.polityIds() == null
                || envelope.territoryField.cultureIds() == null
                || envelope.territoryField.influences() == null) {
            throw new IllegalStateException("WorldSpaceSnapshot territoryField is missing or incomplete");
        }
        if (envelope.settlements == null || envelope.dungeonAnchors == null || envelope.borders == null) {
            throw new IllegalStateException(
                    "WorldSpaceSnapshot is missing required arrays (settlements, dungeonAnchors, borders)"
            );
        }
        TerritoryField safeField = new TerritoryField(
                envelope.territoryField.resolution(),
                List.copyOf(envelope.territoryField.polityIds()),
                List.copyOf(envelope.territoryField.cultureIds()),
                List.copyOf(envelope.territoryField.influences())
        );
        return new WorldSpaceSnapshot(
                envelope.worldExtent,
                safeField,
                List.copyOf(envelope.settlements),
                List.copyOf(envelope.dungeonAnchors),
                List.copyOf(envelope.borders)
        );
    }
}

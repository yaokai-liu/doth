package loi.doth.network;

import io.netty.buffer.ByteBuf;
import loi.doth.Doth;
import loi.doth.world.model.data.WorldSpaceSnapshot;
import loi.doth.world.model.data.WorldSpaceSnapshot.BorderSegment;
import loi.doth.world.model.data.WorldSpaceSnapshot.Settlement;
import loi.doth.world.model.data.WorldSpaceSnapshot.SiteAnchor;
import loi.doth.world.model.data.WorldSpaceSnapshot.TerritoryField;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public record SyncWorldSpacePayload(WorldSpaceSnapshot snapshot) implements CustomPacketPayload {
    public static final Type<SyncWorldSpacePayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(Doth.MOD_ID, "sync_world_space"));

    private static final StreamCodec<ByteBuf, TerritoryField> TERRITORY_FIELD_STREAM_CODEC = StreamCodec.of(
            (buf, f) -> {
                ByteBufCodecs.VAR_INT.encode(buf, f.resolution());
                writeList(buf, f.polityIds(), ByteBufCodecs.STRING_UTF8);
                writeList(buf, f.cultureIds(), ByteBufCodecs.STRING_UTF8);
                writeList(buf, f.influences(), ByteBufCodecs.FLOAT);
            },
            buf -> new TerritoryField(
                    ByteBufCodecs.VAR_INT.decode(buf),
                    readList(buf, ByteBufCodecs.STRING_UTF8),
                    readList(buf, ByteBufCodecs.STRING_UTF8),
                    readList(buf, ByteBufCodecs.FLOAT)
            )
    );

    private static final StreamCodec<ByteBuf, Settlement> SETTLEMENT_STREAM_CODEC = StreamCodec.of(
            (buf, s) -> {
                ByteBufCodecs.STRING_UTF8.encode(buf, s.settlementId());
                ByteBufCodecs.STRING_UTF8.encode(buf, s.regionId());
                ByteBufCodecs.DOUBLE.encode(buf, s.x());
                ByteBufCodecs.DOUBLE.encode(buf, s.y());
                ByteBufCodecs.STRING_UTF8.encode(buf, s.cultureId());
                ByteBufCodecs.STRING_UTF8.encode(buf, s.ownerPolityId());
                ByteBufCodecs.BOOL.encode(buf, s.active());
            },
            buf -> new Settlement(
                    ByteBufCodecs.STRING_UTF8.decode(buf),
                    ByteBufCodecs.STRING_UTF8.decode(buf),
                    ByteBufCodecs.DOUBLE.decode(buf),
                    ByteBufCodecs.DOUBLE.decode(buf),
                    ByteBufCodecs.STRING_UTF8.decode(buf),
                    ByteBufCodecs.STRING_UTF8.decode(buf),
                    ByteBufCodecs.BOOL.decode(buf)
            )
    );

    private static final StreamCodec<ByteBuf, SiteAnchor> ANCHOR_STREAM_CODEC = StreamCodec.of(
            (buf, a) -> {
                ByteBufCodecs.STRING_UTF8.encode(buf, a.dungeonSiteId());
                ByteBufCodecs.STRING_UTF8.encode(buf, a.kind());
                ByteBufCodecs.DOUBLE.encode(buf, a.x());
                ByteBufCodecs.DOUBLE.encode(buf, a.y());
                ByteBufCodecs.STRING_UTF8.encode(buf, a.sourceEventId());
            },
            buf -> new SiteAnchor(
                    ByteBufCodecs.STRING_UTF8.decode(buf),
                    ByteBufCodecs.STRING_UTF8.decode(buf),
                    ByteBufCodecs.DOUBLE.decode(buf),
                    ByteBufCodecs.DOUBLE.decode(buf),
                    ByteBufCodecs.STRING_UTF8.decode(buf)
            )
    );

    private static final StreamCodec<ByteBuf, BorderSegment> BORDER_STREAM_CODEC = StreamCodec.of(
            (buf, b) -> {
                ByteBufCodecs.STRING_UTF8.encode(buf, b.borderType());
                ByteBufCodecs.DOUBLE.encode(buf, b.x1());
                ByteBufCodecs.DOUBLE.encode(buf, b.y1());
                ByteBufCodecs.DOUBLE.encode(buf, b.x2());
                ByteBufCodecs.DOUBLE.encode(buf, b.y2());
                ByteBufCodecs.STRING_UTF8.encode(buf, b.sideA());
                ByteBufCodecs.STRING_UTF8.encode(buf, b.sideB());
            },
            buf -> new BorderSegment(
                    ByteBufCodecs.STRING_UTF8.decode(buf),
                    ByteBufCodecs.DOUBLE.decode(buf),
                    ByteBufCodecs.DOUBLE.decode(buf),
                    ByteBufCodecs.DOUBLE.decode(buf),
                    ByteBufCodecs.DOUBLE.decode(buf),
                    ByteBufCodecs.STRING_UTF8.decode(buf),
                    ByteBufCodecs.STRING_UTF8.decode(buf)
            )
    );

    public static final StreamCodec<ByteBuf, WorldSpaceSnapshot> SNAPSHOT_STREAM_CODEC = StreamCodec.of(
            (buf, snap) -> {
                ByteBufCodecs.DOUBLE.encode(buf, snap.worldExtent());
                TERRITORY_FIELD_STREAM_CODEC.encode(buf, snap.territoryField());
                writeList(buf, snap.settlements(), SETTLEMENT_STREAM_CODEC);
                writeList(buf, snap.dungeonAnchors(), ANCHOR_STREAM_CODEC);
                writeList(buf, snap.borders(), BORDER_STREAM_CODEC);
            },
            buf -> new WorldSpaceSnapshot(
                    ByteBufCodecs.DOUBLE.decode(buf),
                    TERRITORY_FIELD_STREAM_CODEC.decode(buf),
                    readList(buf, SETTLEMENT_STREAM_CODEC),
                    readList(buf, ANCHOR_STREAM_CODEC),
                    readList(buf, BORDER_STREAM_CODEC)
            )
    );

    public static final StreamCodec<ByteBuf, SyncWorldSpacePayload> STREAM_CODEC = StreamCodec.composite(
            SNAPSHOT_STREAM_CODEC,
            SyncWorldSpacePayload::snapshot,
            SyncWorldSpacePayload::new
    );

    public SyncWorldSpacePayload {
        Objects.requireNonNull(snapshot, "snapshot must not be null");
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    private static <T> void writeList(ByteBuf buf, List<T> items, StreamCodec<ByteBuf, T> codec) {
        ByteBufCodecs.VAR_INT.encode(buf, items.size());
        for (T item : items) {
            codec.encode(buf, item);
        }
    }

    private static <T> List<T> readList(ByteBuf buf, StreamCodec<ByteBuf, T> codec) {
        int size = ByteBufCodecs.VAR_INT.decode(buf);
        List<T> out = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            out.add(codec.decode(buf));
        }
        return List.copyOf(out);
    }
}

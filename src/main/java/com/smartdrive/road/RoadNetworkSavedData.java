package com.smartdrive.road;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 每个维度的路网道路存档。 */
public class RoadNetworkSavedData extends SavedData {

    private static final String DATA_NAME = "smartdrive_road_network";
    private static final String TAG_ROADS = "roads";
    private static final String TAG_PLACES = "places";

    private final Map<UUID, RoadSegment> roads = new HashMap<>();
    private final Map<UUID, RoadPlace> places = new HashMap<>();

    public static RoadNetworkSavedData load(CompoundTag tag) {
        RoadNetworkSavedData data = new RoadNetworkSavedData();
        ListTag list = tag.getList(TAG_ROADS, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            RoadSegment road = RoadSegment.load(list.getCompound(i));
            data.roads.put(road.id(), road);
        }
        ListTag places = tag.getList(TAG_PLACES, Tag.TAG_COMPOUND);
        for (int i = 0; i < places.size(); i++) {
            RoadPlace place = RoadPlace.load(places.getCompound(i));
            data.places.put(place.id(), place);
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        ListTag list = new ListTag();
        for (RoadSegment road : roads.values()) {
            list.add(road.save());
        }
        tag.put(TAG_ROADS, list);

        ListTag placeList = new ListTag();
        for (RoadPlace place : places.values()) {
            placeList.add(place.save());
        }
        tag.put(TAG_PLACES, placeList);
        return tag;
    }

    public RoadSegment get(UUID id) {
        return roads.get(id);
    }

    public void put(RoadSegment road) {
        roads.put(road.id(), road);
        setDirty();
    }

    public void remove(UUID id) {
        if (roads.remove(id) != null) {
            places.values().removeIf(place -> id.equals(place.roadId()));
            setDirty();
        }
    }

    public RoadPlace getPlace(UUID id) {
        return places.get(id);
    }

    public void putPlace(RoadPlace place) {
        places.put(place.id(), place);
        setDirty();
    }

    public void removePlace(UUID id) {
        if (places.remove(id) != null) {
            setDirty();
        }
    }

    public List<RoadPlace> placesSorted() {
        List<RoadPlace> list = new ArrayList<>(places.values());
        list.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
        return list;
    }

    public Collection<RoadSegment> all() {
        return new ArrayList<>(roads.values());
    }

    public List<RoadSegment> allSorted() {
        List<RoadSegment> list = new ArrayList<>(roads.values());
        list.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
        return list;
    }

    public static String dataName() {
        return DATA_NAME;
    }
}

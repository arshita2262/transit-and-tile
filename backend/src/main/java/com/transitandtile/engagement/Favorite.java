package com.transitandtile.engagement;

import java.time.Instant;
import java.util.List;

public record Favorite(long hotelId,String name,String location,boolean active,List<String> imageUrls,Instant savedAt) {}

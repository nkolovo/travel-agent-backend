package com.travelagent.app.repositories;

import com.travelagent.app.models.DateItem;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface DateItemRepository extends JpaRepository<DateItem, Long> {
    @Query("SELECT di FROM DateItem di WHERE di.date.id = :dateId AND di.item.id = :itemId")
    List<DateItem> findByDateIdAndItemId(@Param("dateId") Long dateId, @Param("itemId") Long itemId);

    @Query("SELECT di FROM DateItem di WHERE di.date.id = :dateId")
    List<DateItem> findByDateId(@Param("dateId") Long dateId);

    @Query("SELECT di FROM DateItem di WHERE di.item.id = :itemId")
    List<DateItem> findByItemId(@Param("itemId") Long itemId);

    /** Countries of the activities on one itinerary (a Template's countries). */
    @Query("SELECT DISTINCT di.country FROM DateItem di WHERE di.date.itinerary.id = :itineraryId AND di.country IS NOT NULL")
    List<String> findCountriesByItineraryId(@Param("itineraryId") Long itineraryId);

    /** [itinerary id, country] pairs for every itinerary with this status. */
    @Query("SELECT DISTINCT di.date.itinerary.id, di.country FROM DateItem di "
            + "WHERE di.date.itinerary.status = :status AND di.country IS NOT NULL")
    List<Object[]> findItineraryCountriesByStatus(@Param("status") String status);

    /** Countries a planner has put activities in, across their itineraries. */
    @Query("SELECT DISTINCT di.country FROM DateItem di "
            + "WHERE LOWER(di.date.itinerary.agent) = LOWER(:username) AND di.country IS NOT NULL")
    List<String> findCountriesByAgent(@Param("username") String username);
}

package com.derech.poc.logic

/**
 * תיאור קצר של אירועי הנסיעה, אחיד ללוג, לקובץ הנסיעה ולדוח שעל המחשב.
 * originName: שם יישוב המוצא (לאירוע ההתחלה).
 */
object TripText {
    fun note(e: TripEvent, originName: String?, drivenOutsideKm: Double = 0.0): RecordedNote = when (e) {
        is TripEvent.Started -> RecordedNote(
            "START",
            when {
                originName == null -> "התחילה נסיעה מחוץ ליישוב מוכר. היציאה תזוהה לפי מרחק, או לפי היישוב הראשון שתיכנס אליו"
                e.source == OriginSource.NEAR_CITY -> "התחילה נסיעה סמוך ל$originName (מחוץ לשטח הבנוי). נחשבת כיציאה מ$originName"
                e.source == OriginSource.LAST_CITY -> "התחילה נסיעה. ה-GPS נקלט כשכבר היית מחוץ ליישוב, ולכן נקודת המוצא היא המקום האחרון ב$originName"
                else -> "התחילה נסיעה מ$originName. היציאה תזוהה לפי גבולות היישוב"
            } + if (drivenOutsideKm > 0) " (כבר %.1f ק\"מ מקצה הבתים)".format(drivenOutsideKm) else "",
        )
        is TripEvent.CityExit -> RecordedNote(
            "EXIT",
            if (e.cityName != null) "יציאה מהעיר: יצאת מ${e.cityName}, %.1f ק\"מ בדרך מקצה הבתים, ואין יישוב קרוב לפניך".format(e.drivenKm)
            else "יציאה מהעיר: %.1f ק\"מ (אווירי) מנקודת המוצא".format(e.distanceKm),
        )
        is TripEvent.NewOrigin -> RecordedNote("ORIGIN", "נכנסת ל${e.cityName}: הספירה מתחילה ממנו")
        is TripEvent.WaitingForCityAhead -> RecordedNote(
            "WAIT",
            if (e.backToOrigin) "נסעת %.1f ק\"מ בשטח פתוח, אבל הדרך חוזרת ל${e.aheadName ?: "יישוב המוצא"}. זו לא יציאה מהעיר".format(e.drivenKm)
            else "נסעת %.1f ק\"מ מקצה היישוב, אבל לפניך ${e.aheadName ?: "יישוב"}. מחכה לראות אם זה היעד".format(e.drivenKm),
        )
        is TripEvent.Ended -> RecordedNote("END", "הנסיעה הסתיימה")
    }
}

# Dead-reckoning unit test (runs on a normal PC, no Android needed)

Needs the Kotlin command-line compiler (`kotlinc`) and Java.

    kotlinc ../app/src/main/java/com/roadpulse/app/DeadReckoner.kt DeadReckonerTest.kt -include-runtime -d dr.jar
    java -jar dr.jar

Expected last line: `DR TEST OK`. It simulates a 25 s tunnel with a left turn, gyro bias and a tilted phone.

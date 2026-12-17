#!/usr/bin/env python3
"""Output only synthetic fixture SQL. prepare-synthetic-stage.sh verifies the target and counts."""
import sys
from datetime import date,timedelta
def emit(table,columns,rows):
    # All values here are generated, not user input.
    for start in range(0,len(rows),500):
        print('INSERT INTO '+table+' ('+columns+') VALUES '+','.join(rows[start:start+500])+';')
h,c=map(int,sys.argv[1:]);assert 1<=h<=20 and 1<=c<=100
emit('hotel','hotel_id,name,location,city,description,amenities,image_urls,rating,check_in_time,check_out_time,cancellation_policy',[
    f"({1000+n},'Fixture Lodge {n}','Zone {n%24}','Zone {n%24}','Synthetic fixture','[]','[]',4.0,'14:00','11:00','Standard')" for n in range(h+1,501)])
emit('room_type','room_type_id,hotel_id,room_name,description,price_per_night,capacity,total_rooms',[
    f"({5000+n},{1000+h+1+(n-1)%(500-h)},'Fixture {n}','Synthetic',1000,3,60)" for n in range(1,2001-c)])
for b in range(100):
    rows=[]
    for k in range(1000):
        n=b*1000+k;start=date.today()+timedelta(days=(10+n%9 if n%5==0 else -300+n%240))
        rows.append(f"({5001+n%(2000-c)},'FIX-{n}','Fixture Traveller','fixture@example.test','0000000000','{start}','{start+timedelta(days=2)}',1000,2000,'CONFIRMED',1)")
    emit('booking','room_type_id,booking_reference,customer_name,email,phone,check_in,check_out,price_per_night_at_booking,total_amount,status,guest_count',rows)

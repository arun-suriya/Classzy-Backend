-- Which Saturdays of the month a school works (1st to 5th), used when SATURDAY is one of its working days. Existing schools keep every Saturday.
ALTER TABLE institutions ADD COLUMN saturday_weeks VARCHAR(9) NOT NULL DEFAULT '1,2,3,4,5';

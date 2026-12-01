#ifndef __FAN__
#define __FAN__

class Fan {
    private:
        int pin;

    public:
        Fan(int pin);
        void setLevel(int percent);

};

#endif